package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * An artist's releases, as {@link SearchType#ALBUM} results, each list newest first.
 *
 * @param albums albums, EPs and other long releases
 * @param singles singles
 */
public record ArtistReleases(List<SearchResult> albums, List<SearchResult> singles) {

    public int size() {
        return albums.size() + singles.size();
    }
}
