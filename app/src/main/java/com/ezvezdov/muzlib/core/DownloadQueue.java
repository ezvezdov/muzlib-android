package com.ezvezdov.muzlib.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;

/**
 * Downloads songs one after another. An album or artist is added as its tracks (listed
 * through {@link MusicDownloader#tracks}), so every queue item is one song. Songs added
 * while a download runs wait their turn; waiting ones can be removed and the running one
 * cancelled.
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
     * @param trackFraction  progress of the current track, 0..1
     * @param currentTrack   the track being downloaded, or ""
     * @param lastDownloaded where the last downloaded track was saved (file path or content
     *                       URI), or null
     * @param failures       "track: reason" for every failed track
     * @param error          why the whole download failed, or null
     * @param source         the id of the album or artist this song was added with, or null
     */
    public record Item(long id, SearchResult result, AudioFormat format, State state, int completed, int total,
                       float trackFraction, String currentTrack, String lastDownloaded, List<String> failures,
                       String error, boolean cancelRequested, String source) {

        /** Overall progress, 0..100. */
        public int percent() {
            int shown = Math.max(total, completed);
            return shown > 0 ? (int) Math.min(100, (completed + trackFraction) * 100 / shown) : 0;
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

    /** Sums up a queue snapshot. */
    public static Progress progress(List<Item> items) {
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
                running += item.trackFraction();
            }
        }
        int percent = total > 0 ? (int) Math.min(100, (finished + running) * 100 / total) : 0;
        return new Progress(total, finished, done, failed, percent);
    }

    public interface Listener {
        /** The queue changed; {@code items} is the whole queue in order. */
        void onQueueChanged(List<Item> items);
    }

    private final MusicDownloader downloader;
    private final Executor worker;
    private final Executor lister;
    private final List<Entry> entries = new ArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private long nextId = 1;
    private boolean working;

    /**
     * @param worker runs the downloads; must run tasks one at a time, off the main thread
     * @param lister lists the tracks of added albums and artists, off the main thread
     */
    public DownloadQueue(MusicDownloader downloader, Executor worker, Executor lister) {
        this.downloader = downloader;
        this.worker = worker;
        this.lister = lister;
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
            Entry existing = queuedLocked(result.id());
            if (existing != null) {
                return existing.id;
            }
            Entry entry = new Entry(nextId++, result, format, null);
            entries.add(entry);
            id = entry.id;
            if (result.type() == SearchType.SONG) {
                startNextLocked();
            } else {
                entry.state = State.ADDING;
                lister.execute(() -> listTracks(entry));
            }
        }
        changed();
        return id;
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
     * Removes a waiting, finished or still-listing item, or asks the running one to stop (it stops after
     * its current track and then shows as cancelled).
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
                worker.execute(() -> run(entry));
                return;
            }
        }
    }

    private void run(Entry entry) {
        DownloadSummary summary = null;
        String error = null;
        try {
            summary = downloader.download(entry.result, entry.format, new EntryListener(entry));
        } catch (MuzlibException e) {
            error = e.getMessage();
        } catch (RuntimeException e) {
            error = String.valueOf(e);
        }
        synchronized (this) {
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
            entry.trackFraction = 0;
            entry.currentTrack = "";
            working = false;
            startNextLocked();
        }
        changed();
    }

    private void changed() {
        if (listeners.isEmpty()) {
            return;
        }
        List<Item> items = items();
        for (Listener listener : listeners) {
            listener.onQueueChanged(items);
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
        float trackFraction;
        int trackPercent = -1;
        String currentTrack = "";
        String lastDownloaded;
        final List<String> failures = new ArrayList<>();
        String error;
        volatile boolean cancelRequested;

        Entry(long id, SearchResult result, AudioFormat format, String source) {
            this.id = id;
            this.result = result;
            this.format = format;
            this.source = source;
        }

        Item snapshot() {
            return new Item(id, result, format, state, completed, total, trackFraction, currentTrack,
                    lastDownloaded, List.copyOf(failures), error, cancelRequested, source);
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

        @Override
        public void onTrackStarted(String title, int index, int total) {
            synchronized (DownloadQueue.this) {
                entry.total = total;
                entry.currentTrack = title;
                entry.trackFraction = 0;
                entry.trackPercent = -1;
            }
            changed();
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
            if (stage != Stage.DOWNLOADING || totalBytes <= 0) {
                return;
            }
            int percent = (int) Math.min(100, downloadedBytes * 100 / totalBytes);
            synchronized (DownloadQueue.this) {
                // yt-dlp reports many times a second; only tell listeners when the number changes
                if (percent == entry.trackPercent) {
                    return;
                }
                entry.trackPercent = percent;
                entry.trackFraction = percent / 100f;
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
            entry.trackFraction = 0;
            entry.trackPercent = -1;
        }
    }
}
