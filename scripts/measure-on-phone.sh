#!/usr/bin/env bash
# Responsiveness measurements on a real phone, the same as the emulator ones in
# docs/evaluation-week4.md (P1-P4), so the report can compare them.
#
#   scripts/measure-on-phone.sh <adb serial>      e.g. scripts/measure-on-phone.sh 192.168.1.20:5555
#
# Needs the current Muzlib build installed on the phone (the MuzlibTiming log lines and the
# StrictMode check come from it; StrictMode only reports in a debug build). The script only
# starts and stops Muzlib and reads Muzlib's own log tag and frame statistics. Steps that need
# you (searching, scrolling, starting a download) are announced and wait for Enter.
# Results: docs/evaluation/logs/phone-<date>.log
set -euo pipefail

SERIAL="${1:?usage: $0 <adb serial>}"
PKG=com.ezvezdov.muzlib
OUT="$(dirname "$0")/../docs/evaluation/logs/phone-$(date +%Y%m%d-%H%M).log"
adb() { command adb -s "$SERIAL" "$@"; }
say() { echo "$*" | tee -a "$OUT"; }
wait_for_you() { read -r -p ">>> $* Press Enter when done. " _; }
timing() { adb logcat -d -s MuzlibTiming:I | grep -o "MuzlibTiming: .*" | sed 's/MuzlibTiming: //'; }
frames() {
    adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames rendered|Janky frames:|50th percentile|90th percentile|95th percentile|99th percentile|Number Slow UI thread" | sed 's/^ *//'
}

: > "$OUT"
say "== Device"
say "model: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r'), ABI $(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
say "Muzlib: $(adb shell dumpsys package $PKG | grep -m1 -E 'versionName' | tr -d ' \r'), installed $(adb shell dumpsys package $PKG | grep -m1 lastUpdateTime | sed 's/.*=//' | tr -d '\r')"
say "debuggable (StrictMode reports only then): $(adb shell dumpsys package $PKG | grep -c 'DEBUGGABLE' || true)"

say ""
say "== P1 cold start, 3 runs (screen shown / engine ready)"
for run in 1 2 3; do
    adb shell am force-stop "$PKG"; sleep 2; adb logcat -c
    shown=$(adb shell am start -W -n "$PKG/.ui.MainActivity" | grep TotalTime | tr -d '\r' | sed 's/.*: //')
    engine=""
    for _ in $(seq 1 30); do
        engine=$(timing | grep -o "engine ready in [0-9]* ms" | head -1 || true)
        [ -n "$engine" ] && break; sleep 1
    done
    say "run $run: screen shown in ${shown} ms; ${engine:-engine ready line not found (older build?)}"
done

say ""
say "== P2 search time, idle"
adb logcat -c
wait_for_you "Do 3 searches (e.g. 'daft punk', 'the strokes', 'rammstein'), each after the previous one shows results."
timing | grep "search took" | tee -a "$OUT" || say "(no search lines)"

say ""
say "== P3 frames while scrolling, idle"
adb shell dumpsys gfxinfo "$PKG" reset > /dev/null
wait_for_you "Scroll the search results up and down quickly for about 15 seconds."
frames | tee -a "$OUT"

say ""
say "== P2 and P3 while an album downloads"
wait_for_you "Start downloading an album (one not in your library yet) and wait until a song is 'Finding audio' or 'Downloading'."
adb logcat -c
wait_for_you "Do the same 3 searches again."
timing | grep "search took" | tee -a "$OUT" || say "(no search lines)"
adb shell dumpsys gfxinfo "$PKG" reset > /dev/null
wait_for_you "Scroll the search results up and down quickly for about 15 seconds (download still running)."
frames | tee -a "$OUT"

say ""
say "== P4 StrictMode reports in this Muzlib process (debug builds only)"
pid=$(adb shell pidof "$PKG" | tr -d '\r')
say "violations: $(adb logcat -d --pid="$pid" | grep -c 'StrictMode policy violation' || true)"

say ""
say "Saved to $OUT. You can stop the test download from the queue (Stop all)."
