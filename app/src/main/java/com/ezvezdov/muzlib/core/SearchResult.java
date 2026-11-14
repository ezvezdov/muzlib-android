package com.ezvezdov.muzlib.core;

/**
 * One search match.
 *
 * @param id    opaque identifier, only meaningful to the {@link MusicDownloader} that returned it
 * @param title human-readable description, e.g. "Artist - Title"
 */
public record SearchResult(String id, SearchType type, String title) {
}
