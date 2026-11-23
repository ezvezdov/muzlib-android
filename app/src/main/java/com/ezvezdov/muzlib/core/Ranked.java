package com.ezvezdov.muzlib.core;

/**
 * Something on an artist page (an album, a single or a song) with what it can be sorted by.
 *
 * @param result     the album, single or song
 * @param year       its release year, or 0 if unknown
 * @param popularity its place in the service's popularity order, 0 being the most popular
 */
public record Ranked(SearchResult result, int year, int popularity) {
}
