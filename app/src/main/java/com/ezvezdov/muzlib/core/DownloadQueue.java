package com.ezvezdov.muzlib.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * Downloads songs one after another. An album or artist is added as its tracks (listed
 * through {@link MusicDownloader#tracks}), so every queue item is one song. Songs added
 * while a download runs wait their turn; waiting ones can be removed and the running one
 * cancelled.
 *
 * <p>What's left to download is saved to a {@link QueueStore} whenever the queue changes
 * (see {@link #restoreFrom}), so it can be picked up again if the process is ended.
 *
 * <p>Thread-safe. Downloads run on the given executor; listeners are called on whichever
 * thread changed the queue (the executor's, or the caller's), so UIs must hop to their
 * own thread.
 */
public final class DownloadQueue {

    public enum State {
        /** An album or artist whose tracks are being listed; replaced by them when done. */
        ADDING,
        QUEUED,
        DOWNLOADING,
        /** Every track was downloaded (or was already in the library). */
        DONE,
        /** The download failed, or some of its tracks did ({@link Item#failures()}). */
        FAILED,
        CANCELLED;

        public boolean finished() {
            return this == DONE || this == FAILED || this == CANCELLED;
        }
    }

    /**
     * A snapshot of one queued download.
     *
     * @param completed      tracks finished so far (downloaded, skipped or failed)
     * @param total          tracks in the download; 0 until known
     * @param step           the current track's step while downloading, or null
     * @param stepPercent    for {@link SongProgress.Step#DOWNLOADING}, how much of the audio
     *                       has arrived (0..100), or -1 if unknown
     * @param stepStartedAt  when the current step started (the queue's clock, milliseconds)
     * @param stepExpectedMillis how long the current step is expected to take
     * @param currentTrack   the track being downloaded, or ""
     * @param lastDownloaded where the last downloaded track was saved (file path or content
     *                       URI), or null
     * @param failures       "track: reason" for every failed track
     * @param error          why the whole download failed, or null
     * @param source         the id of the album or artist this song was added with, or null
     * @param retrying       the service couldn't be reached; the download is tried again soon
     */
    public record Item(long id, SearchResult result, AudioFormat format, State state, int completed, int total,
                       SongProgress.Step step, int stepPercent, long stepStartedAt, long stepExpectedMillis,
                       String currentTrack, String lastDownloaded, List<String> failures,
                       String error, boolean cancelRequested, String source, boolean retrying) {

        /** How far into its current track the download is at {@code now}, 0..1 (estimated, see {@link SongProgress}). */
        public float trackFraction(long now) {
            if (state != State.DOWNLOADING || step == null) {
                return 0;
            }
            return SongProgress.fraction(step, stepPercent, now - stepStartedAt, stepExpectedMillis);
        }

        /** Overall progress of this item at {@code now}, 0..100. */
        public int percent(long now) {
            int shown = Math.max(total, completed);
            if (state == State.DOWNLOADING && shown == 0) {
                shown = 1; // a song, before the engine says how many tracks it has
            }
            return shown > 0 ? (int) Math.min(100, (completed + trackFraction(now)) * 100 / shown) : 0;
        }
    }

    /**
     * The whole queue at a glance, for the collapsed bar.
     *
     * @param total    songs in the queue (albums and artists still being listed don't count yet)
     * @param finished songs done, failed or stopped
     * @param done     songs downloaded
     * @param failed   songs that failed
     * @param percent  overall progress, 0..100, including the running song's progress
     */
    public record Progress(int total, int finished, int done, int failed, int percent) {
    }

    /** Sums up a queue snapshot at {@code now} (the queue's {@link #now() clock}). */
    public static Progress progress(List<Item> items, long now) {
        int total = 0;
        int finished = 0;
        int done = 0;
        int failed = 0;
        float running = 0;
        for (Item item : items) {
            if (item.state() == State.ADDING) {
                continue;
            }
            total++;
            if (item.state().finished()) {
                finished++;
                if (item.state() == State.DONE) {
                    done++;
                } else if (item.state() == State.FAILED) {
                    failed++;
                }
            } else if (item.state() == State.DOWNLOADING) {
                running += item.trackFraction(now);
            }
        }
        int percent = total > 0 ? (int) Math.min(100, (finished + running) * 100 / total) : 0;
        return new Progress(total, finished, done, failed, percent);
    }

    /**
     * Something left to download, as saved to a {@link QueueStore}: an unfinished song, or an
     * album or artist whose tracks were still being listed.
     *
     * @param source the id of the album or artist a song was added with, or null
     */
    public record Pending(SearchResult result, AudioFormat format, String source) {
    }

    public interface Listener {
        /** The queue changed; {@code items} is the whole queue in order. */
        void onQueueChanged(List<Item> items);
    }

    private final MusicDownloader downloader;
    private final Executor worker;
    private final Executor lister;
    private final LongSupplier clock;
    private final SongProgress songProgress = new SongProgress();
    /**
     * Pauses before trying a download again when the service couldn't be reached
     * ({@link MuzlibException.Kind#CONNECTION}; e.g. the
     * phone lost its connection), so one outage doesn't fail the whole queue: growing pauses
     * that together ride out about four minutes without a connection.
     */
    private long[] retryDelaysMillis = {5_000, 15_000, 30_000, 60_000, 120_000};
    private final List<Entry> entries = new ArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private long nextId = 1;
    private boolean working;
    private QueueStore store = QueueStore.NONE;
    /** What was last handed to the store, so unchanged queues aren't saved again. */
    private List<Pending> saved = List.of();

    /**
     * @param worker runs the downloads; must run tasks one at a time, off the main thread
     * @param lister lists the tracks of added albums and artists, off the main thread
     */
    public DownloadQueue(MusicDownloader downloader, Executor worker, Executor lister) {
        this(downloader, worker, lister, System::currentTimeMillis);
    }

    /** @param clock milliseconds, for progress estimates; replaceable in tests */
    public DownloadQueue(MusicDownloader downloader, Executor worker, Executor lister, LongSupplier clock) {
        this.downloader = downloader;
        this.worker = worker;
        this.lister = lister;
        this.clock = clock;
    }

    /**
     * The clock the queue's progress estimates use. While something downloads, UIs redraw
     * with {@link #progress(List, long)} at {@code now()} every so often, since the
     * estimate moves without the queue changing.
     */
    public long now() {
        return clock.getAsLong();
    }

    /**
     * Adds a song to the end of the queue, or an album or artist as its tracks, starting
     * the first one if nothing is downloading. Songs already waiting or downloading aren't
     * added again.
     *
     * @return the new item's id (for an album or artist, the id of its placeholder while
     *         its tracks are listed); if the result is already queued, that item's id
     */
    public long add(SearchResult result, AudioFormat format) {
        long id;
        synchronized (this) {
            id = addLocked(result, format, null);
        }
        changed();
        return id;
    }

    private long addLocked(SearchResult result, AudioFormat format, String source) {
        Entry existing = queuedLocked(result.id());
        if (existing != null) {
            return existing.id;
        }
        Entry entry = new Entry(nextId++, result, format, source);
        entries.add(entry);
        if (result.type() == SearchType.SONG) {
            startNextLocked();
        } else {
            entry.state = State.ADDING;
            lister.execute(() -> listTracks(entry));
        }
        return entry.id;
    }

    /**
     * Adds back what {@code store} kept from an earlier process (a song that was downloading
     * starts over; the engine skips tracks already in the library) and saves to it from now
     * on. Call once, before the queue is used.
     */
    public void restoreFrom(QueueStore store) {
        List<Pending> pending = store.load();
        synchronized (this) {
            this.store = store;
            saved = List.copyOf(pending);
            for (Pending item : pending) {
                addLocked(item.result(), item.format(), item.source());
            }
        }
        changed();
    }

    /** Whether something is still waiting, being listed or downloading. */
    public synchronized boolean hasWork() {
        for (Entry entry : entries) {
            if (!entry.state.finished()) {
                return true;
            }
        }
        return false;
    }

    private Entry queuedLocked(String resultId) {
        for (Entry entry : entries) {
            if (!entry.state.finished() && entry.result.id().equals(resultId)) {
                return entry;
            }
        }
        return null;
    }

    /** Replaces an album or artist placeholder with its tracks. */
    private void listTracks(Entry placeholder) {
        List<SearchResult> tracks = null;
        String error = null;
        try {
            tracks = downloader.tracks(placeholder.result);
        } catch (MuzlibException e) {
            error = e.getMessage();
        } catch (RuntimeException e) {
            error = String.valueOf(e);
        }
        synchronized (this) {
            int index = entries.indexOf(placeholder);
            if (index < 0) {
                return; // removed while its tracks were listed
            }
            if (error != null) {
                placeholder.state = State.FAILED;
                placeholder.error = error;
            } else {
                entries.remove(index);
                for (SearchResult track : tracks) {
                    if (queuedLocked(track.id()) == null) {
                        entries.add(index++, new Entry(nextId++, track, placeholder.format, placeholder.result.id()));
                    }
                }
                startNextLocked();
            }
        }
        changed();
    }

    /**
     * Removes a waiting, finished or still-listing item, or asks the running one to stop (it
     * stops at the engine's next progress report and then shows as cancelled).
     */
    public void remove(long id) {
        synchronized (this) {
            Entry entry = find(id);
            if (entry == null) {
                return;
            }
            if (entry.state == State.DOWNLOADING) {
                entry.cancelRequested = true;
            } else {
                entries.remove(entry);
            }
        }
        changed();
    }

    /**
     * Tries a failed or stopped item again, in its place in the queue: a song is queued
     * again, an album or artist whose tracks couldn't be listed is listed again.
     *
     * @return false if there's no such item or it isn't failed or stopped
     */
    public boolean retry(long id) {
        synchronized (this) {
            Entry entry = find(id);
            if (entry == null || (entry.state != State.FAILED && entry.state != State.CANCELLED)) {
                return false;
            }
            entry.completed = 0;
            entry.total = 0;
            entry.failures.clear();
            entry.error = null;
            entry.lastDownloaded = null;
            entry.cancelRequested = false;
            if (entry.result.type() == SearchType.SONG) {
                entry.state = State.QUEUED;
                startNextLocked();
            } else {
                entry.state = State.ADDING;
                lister.execute(() -> listTracks(entry));
            }
        }
        changed();
        return true;
    }

    /** Stops everything: removes waiting and still-listing items, and stops the running one. */
    public void stopAll() {
        synchronized (this) {
            for (Entry entry : new ArrayList<>(entries)) {
                if (entry.state == State.DOWNLOADING) {
                    entry.cancelRequested = true;
                } else if (!entry.state.finished()) {
                    entries.remove(entry);
                }
            }
        }
        changed();
    }

    /** Removes every finished item. */
    public void clearFinished() {
        synchronized (this) {
            entries.removeIf(entry -> entry.state.finished());
        }
        changed();
    }

    public synchronized List<Item> items() {
        List<Item> items = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            items.add(entry.snapshot());
        }
        return Collections.unmodifiableList(items);
    }

    public synchronized Optional<Item> item(long id) {
        Entry entry = find(id);
        return entry == null ? Optional.empty() : Optional.of(entry.snapshot());
    }

    /** Adds a listener and tells it the current queue straight away. */
    public void addListener(Listener listener) {
        listeners.add(listener);
        listener.onQueueChanged(items());
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private Entry find(long id) {
        for (Entry entry : entries) {
            if (entry.id == id) {
                return entry;
            }
        }
        return null;
    }

    private void startNextLocked() {
        if (working) {
            return;
        }
        for (Entry entry : entries) {
            if (entry.state == State.QUEUED) {
                working = true;
                entry.state = State.DOWNLOADING;
                entry.enter(SongProgress.Step.PREPARING, now());
                entry.stepExpected = songProgress.expectedMillis(SongProgress.Step.PREPARING);
                worker.execute(() -> run(entry));
                return;
            }
        }
    }

    /** For tests: how long to wait before each retry after a connection problem. */
    void setRetryDelays(long... millis) {
        retryDelaysMillis = millis;
    }

    private void run(Entry entry) {
        DownloadSummary summary = null;
        String error = null;
        for (int attempt = 0; ; attempt++) {
            try {
                summary = downloader.download(entry.result, entry.format, new EntryListener(entry));
                break;
            } catch (MuzlibException e) {
                error = e.getMessage();
                if (e.getKind() != MuzlibException.Kind.CONNECTION || attempt >= retryDelaysMillis.length
                        || !waitToRetry(entry, retryDelaysMillis[attempt])) {
                    break;
                }
                error = null;
            } catch (RuntimeException e) {
                error = String.valueOf(e);
                break;
            }
        }
        if (summary == null && entry.cancelRequested) {
            // Stopped while waiting to retry
            summary = new DownloadSummary(0, 0, 0, true);
            error = null;
        }
        synchronized (this) {
            entry.retrying = false;
            entry.error = error;
            if (error != null) {
                entry.state = State.FAILED;
            } else if (summary.cancelled()) {
                entry.state = State.CANCELLED;
            } else if (summary.failed() > 0) {
                entry.state = State.FAILED;
            } else {
                entry.state = State.DONE;
            }
            entry.step = null;
            entry.stepPercent = -1;
            entry.currentTrack = "";
            working = false;
            startNextLocked();
        }
        changed();
    }

    /** Waits before a retry, showing it; false if the download was stopped meanwhile. */
    private boolean waitToRetry(Entry entry, long delayMillis) {
        synchronized (this) {
            entry.retrying = true;
            entry.step = null;
        }
        changed();
        // Real time, not the (replaceable) progress clock
        long end = System.nanoTime() + delayMillis * 1_000_000;
        try {
            while (!entry.cancelRequested && System.nanoTime() < end) {
                Thread.sleep(Math.min(250, Math.max(1, (end - System.nanoTime()) / 1_000_000)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        synchronized (this) {
            entry.retrying = false;
            if (!entry.cancelRequested) {
                entry.enter(SongProgress.Step.PREPARING, now());
                entry.stepExpected = songProgress.expectedMillis(SongProgress.Step.PREPARING);
            }
        }
        changed();
        return !entry.cancelRequested;
    }

    private void changed() {
        save();
        if (listeners.isEmpty()) {
            return;
        }
        List<Item> items = items();
        for (Listener listener : listeners) {
            listener.onQueueChanged(items);
        }
    }

    /**
     * Hands what's left to download to the store if it changed. Under the lock, so saves
     * reach the store in the order the queue changed (the store doesn't block).
     */
    private synchronized void save() {
        List<Pending> pending = new ArrayList<>();
        for (Entry entry : entries) {
            if (!entry.state.finished()) {
                pending.add(new Pending(entry.result, entry.format, entry.source));
            }
        }
        if (!pending.equals(saved)) {
            saved = List.copyOf(pending);
            store.save(saved);
        }
    }

    /** Mutable state of one item; guarded by the queue's lock. */
    private static final class Entry {
        final long id;
        final SearchResult result;
        final AudioFormat format;
        final String source;
        State state = State.QUEUED;
        int completed;
        int total;
        SongProgress.Step step;
        int stepPercent = -1;
        long stepStartedAt;
        long stepExpected;
        String currentTrack = "";
        String lastDownloaded;
        final List<String> failures = new ArrayList<>();
        String error;
        volatile boolean cancelRequested;
        boolean retrying;

        Entry(long id, SearchResult result, AudioFormat format, String source) {
            this.id = id;
            this.result = result;
            this.format = format;
            this.source = source;
        }

        Item snapshot() {
            return new Item(id, result, format, state, completed, total, step, stepPercent, stepStartedAt, stepExpected,
                    currentTrack, lastDownloaded, List.copyOf(failures), error, cancelRequested, source, retrying);
        }

        void enter(SongProgress.Step next, long now) {
            step = next;
            stepPercent = -1;
            stepStartedAt = now;
        }
    }

    /** Turns the engine's callbacks into changes of one entry. */
    private final class EntryListener implements DownloadListener {
        private final Entry entry;

        EntryListener(Entry entry) {
            this.entry = entry;
        }

        @Override
        public boolean isCancelled() {
            return entry.cancelRequested;
        }

        /** Moves to a later step, learning how long the one it leaves took. */
        private void step(SongProgress.Step next) {
            long now = now();
            if (entry.step != null) {
                songProgress.learn(entry.step, now - entry.stepStartedAt);
            }
            entry.enter(next, now);
            entry.stepExpected = songProgress.expectedMillis(next);
        }

        @Override
        public void onTrackStarted(String title, int index, int total) {
            synchronized (DownloadQueue.this) {
                entry.total = total;
                entry.currentTrack = title;
                // The track's metadata and lyrics are fetched by now; yt-dlp looks for the audio
                step(SongProgress.Step.FINDING_AUDIO);
            }
            changed();
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
            SongProgress.Step next = SongProgress.Step.of(stage);
            int percent = stage == Stage.DOWNLOADING && totalBytes > 0
                    ? (int) Math.min(100, downloadedBytes * 100 / totalBytes) : -1;
            synchronized (DownloadQueue.this) {
                if (entry.step != null && next.ordinal() < entry.step.ordinal()) {
                    return; // steps only go forward
                }
                if (next != entry.step) {
                    step(next);
                } else if (percent == entry.stepPercent) {
                    // yt-dlp reports many times a second; only tell listeners when the number changes
                    return;
                }
                entry.stepPercent = percent;
            }
            changed();
        }

        @Override
        public void onTrackDownloaded(String title, String path) {
            synchronized (DownloadQueue.this) {
                entry.lastDownloaded = path;
                advance();
            }
            changed();
        }

        @Override
        public void onTrackSkipped(String title) {
            synchronized (DownloadQueue.this) {
                advance();
            }
            changed();
        }

        @Override
        public void onTrackFailed(String title, String reason) {
            synchronized (DownloadQueue.this) {
                entry.failures.add(title + ": " + reason);
                advance();
            }
            changed();
        }

        private void advance() {
            entry.completed++;
            // The next track (of a download with several) starts over
            step(SongProgress.Step.PREPARING);
        }
    }
}
