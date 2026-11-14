package com.ezvezdov.muzlib.core;

/** How a {@link MusicDownloader#download} call went, counted per track. */
public record DownloadSummary(int downloaded, int skipped, int failed) {
}
