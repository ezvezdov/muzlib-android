package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * What an album page shows.
 *
 * @param songs its tracks ({@link SearchType#SONG} results), in album order
 * @param year  its release year, or 0 if unknown
 * @param artists its artists ({@link SearchType#ARTIST} results); empty if unknown
 */
public record AlbumPage(List<SearchResult> songs, int year, List<SearchResult> artists) {
}
