package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * What an artist page shows.
 *
 * @param albums  albums, EPs and other long releases
 * @param singles singles
 * @param songs   the artist's songs ({@link SearchType#SONG} results), with their album's year
 * @param imageUrl a large picture of the artist, or empty
 */
public record ArtistPage(List<Ranked> albums, List<Ranked> singles, List<Ranked> songs, String imageUrl) {

    /** Albums and singles. */
    public int releaseCount() {
        return albums.size() + singles.size();
    }

    /** The same page with albums, singles and songs in the given order. */
    public ArtistPage sorted(ReleaseSort sort) {
        return new ArtistPage(sort.sort(albums), sort.sort(singles), sort.sort(songs), imageUrl);
    }
}
