package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * Port: keeps what is left to download across the app's process being ended, so the
 * {@link DownloadQueue} can carry on when Android starts the app again (e.g. a background
 * worker restarted after the system killed the app).
 *
 * <p>Implementations live outside the core (on Android, a JSON file in app storage).
 */
public interface QueueStore {

    /** Stores nothing, for a queue that doesn't need to outlive the process. */
    QueueStore NONE = new QueueStore() {
        @Override
        public List<DownloadQueue.Pending> load() {
            return List.of();
        }

        @Override
        public void save(List<DownloadQueue.Pending> pending) {
        }
    };

    /** What was left to download when the queue last saved, oldest first; empty if nothing. */
    List<DownloadQueue.Pending> load();

    /**
     * Replaces what's stored. Called with the queue's lock held, in the order the queue
     * changed, so it must not block: write in the background, in order.
     */
    void save(List<DownloadQueue.Pending> pending);
}
