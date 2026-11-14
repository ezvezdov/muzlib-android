package com.ezvezdov.muzlib.core;

/** Receives progress while {@link MusicDownloader#download} runs. */
public interface DownloadListener {

    /**
     * A track is about to be processed.
     *
     * @param index position of the track, starting at 1
     * @param total number of tracks in the download, or -1 if unknown
     */
    void onTrackStarted(String title, int index, int total);

    /**
     * Progress within the current track.
     *
     * @param downloadedBytes bytes downloaded so far, or -1 if unknown (only for {@link Stage#DOWNLOADING})
     * @param totalBytes      expected size in bytes, or -1 if unknown (only for {@link Stage#DOWNLOADING})
     */
    void onProgress(Stage stage, long downloadedBytes, long totalBytes);

    /** The track was saved to the library at {@code path}. */
    void onTrackDownloaded(String title, String path);

    /** The track was already in the library and was not downloaded again. */
    void onTrackSkipped(String title);

    /** The track could not be downloaded; the download continues with the next track. */
    void onTrackFailed(String title, String reason);

    /**
     * Polled before each track; returning true stops the download there. A track that
     * is already being downloaded is finished first.
     */
    default boolean isCancelled() {
        return false;
    }
}
