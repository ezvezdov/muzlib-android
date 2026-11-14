package com.ezvezdov.muzlib.core;

/**
 * How a {@link MusicDownloader#download} call went, counted per track.
 *
 * @param cancelled whether the download stopped early because the listener asked to
 */
public record DownloadSummary(int downloaded, int skipped, int failed, boolean cancelled) {
}
