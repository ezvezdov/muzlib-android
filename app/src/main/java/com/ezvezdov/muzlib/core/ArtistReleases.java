package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * An artist's releases.
 *
 * @param albums albums, EPs and other long releases
 * @param singles singles
 */
public record ArtistReleases(List<Release> albums, List<Release> singles) {

    public int size() {
        return albums.size() + singles.size();
    }

    /** Both lists in the given order. */
    public ArtistReleases sorted(ReleaseSort sort) {
        return new ArtistReleases(sort.sort(albums), sort.sort(singles));
    }
}
