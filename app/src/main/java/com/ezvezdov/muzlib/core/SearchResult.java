package com.ezvezdov.muzlib.core;

/**
 * One search match.
 *
 * @param id           opaque identifier, only meaningful to the {@link MusicDownloader} that returned it
 * @param title        human-readable description, e.g. "Artist - Title"
 * @param name         the song, album or artist name
 * @param artists      the artists, comma separated (the artist itself for {@link SearchType#ARTIST})
 * @param album        the album a song is on; empty for other types
 * @param thumbnailUrl a small cover or artist picture, or empty if there is none
 * @param info         extra details, e.g. "Album · 2001" for an artist's release; may be empty
 * @param link         where to open or share it on YouTube Music, or empty
 */
public record SearchResult(String id, SearchType type, String title, String name,
                           String artists, String album, String thumbnailUrl, String info, String link) {
}
