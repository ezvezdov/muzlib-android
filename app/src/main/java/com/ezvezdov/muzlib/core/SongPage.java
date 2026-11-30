package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * Where a song leads: its album and its artists, as results that can be opened.
 *
 * @param album   the album the song is on, or {@code null} if unknown
 * @param artists the song's artists (may be empty)
 */
public record SongPage(SearchResult album, List<SearchResult> artists) {
}
