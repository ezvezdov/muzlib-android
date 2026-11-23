package com.ezvezdov.muzlib.core;

/**
 * One of an artist's releases, with what it can be sorted by.
 *
 * @param album      the release, an {@link SearchType#ALBUM} result
 * @param year       the release year, or 0 if unknown
 * @param popularity its place in the service's popularity order, 0 being the most popular
 */
public record Release(SearchResult album, int year, int popularity) {
}
