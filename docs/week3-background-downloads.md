# Week 3: background downloads (Asynchronous Background Processing)

**Date:** 2026-11-30 · **Device:** Android 17 emulator (x86_64, API 37)

## Problem
Downloads already ran off the main thread: the core `DownloadQueue` hands each song to the
engine, which downloads on a Python thread and reports progress through callbacks. But
nothing told Android that this work mattered. Once the user left the app, Android could end
the process at any time and the queue (kept only in memory) was lost. The topic's reliability
scenario "app sent to background" failed by design.

## Design
Two additions, one per side of the port:

| Part | Where | What it does |
|---|---|---|
| `QueueStore` | **port** in the core (plain Java) | The queue saves what's left to download (unfinished songs, and albums whose tracks were still being listed) whenever its membership changes, and restores it on start (`DownloadQueue.restoreFrom`). Progress updates don't trigger saves. |
| `JsonQueueStore` | adapter (`storage`) | Implements the port with a JSON file in app storage. Writes happen in order on a background thread and replace the file atomically (write to `.tmp`, then rename). |
| `DownloadWorker` | adapter (`work`), WorkManager | A foreground worker (service type `dataSync`) that runs while the queue has work, so Android treats the app as doing user-visible work. It shows "Downloading 3 of 14" with the current song, a progress bar and a **Stop** action, and a summary ("12 songs downloaded, 1 failed") if the app isn't on screen when it finishes. |
| `MuzlibApplication` | composition root | Creates the queue, restores it from the store, applies the saved cookie choice, and starts the worker whenever the queue goes from idle to busy (`APPEND_OR_REPLACE`, so work added while a worker is finishing gets a new worker). |

The worker **supervises** the queue instead of downloading itself. This follows from a
Week 2 finding: the embedded Python interpreter must be used from a single thread (two
threads calling into Chaquopy deadlocked), so all Python calls already go through one thread
in `ChaquopyMuzlibAdapter`. Running a WorkManager job per song would have meant either a
second path into Python or blocking WorkManager's threads on the adapter's thread. Instead,
WorkManager gives the queue what it lacked: a foreground lifecycle, a progress notification,
and a restart after process death.

Retries happen at two levels: the queue retries a song after connection problems (5, 15 and
30 seconds; extended in week 4 to 5, 15, 30, 60 and 120 seconds, for connection errors only:
see `evaluation-week4.md`), and WorkManager restarts the whole worker if the system stops it or ends the
process.

### Alternatives considered
- **A plain foreground `Service`** would keep the process alive, but it isn't restarted after
  the process is ended (a sticky service restart has no guarantees and no backoff), so the
  saved queue would only be picked up the next time the user opened the app.
- **One WorkManager job per song**, with WorkManager as the queue, conflicts with the
  single-thread rule above and would move queue logic (ordering, cancel, progress estimates,
  the album placeholder) out of the testable core into Android code.

## Evidence

| Test | Result |
|---|---|
| Unit tests (`DownloadQueueTest`) | 5 new tests: saves what's left after each change, progress alone doesn't save, restores songs with their format and album, an album being listed is listed again, stopped downloads aren't restored. 54 tests pass in total. |
| Architecture test | The core may not import `work`, `storage` or `playback`; those adapters may not import Chaquopy. Passes. |
| Album download, app sent to background | BANDANA I (14 songs) kept downloading after Home. `dumpsys` shows WorkManager's `SystemForegroundService` in the foreground with type `dataSync` (`types=0x1`) and notification 2001. The shade shows "Downloading 3 of 14", the song and Stop. |
| Process killed mid-download (`kill -9`) | The system restarted the app within a second ("Start proc … for bound-service SystemJobService"). WorkManager put the worker back in the foreground and the queue went on from the saved file ("Downloading 2 of 11"). |
| Stop in the notification | The queue stopped, the foreground service and its notification went away, the saved queue became `[]`, and the summary notification appeared. |

Not tested yet (Week 4 evaluation): losing the network mid-download on a real device,
Android's 6-hour limit for `dataSync` foreground services (the worker returns `retry` and
WorkManager runs it again later), and a reboot (WorkManager reschedules unfinished work after
boot; the worker then restores the saved queue, but this hasn't been tried).
