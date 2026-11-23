package com.ezvezdov.muzlib.ui;

import android.util.LruCache;

import com.ezvezdov.muzlib.core.ArtistPage;

/**
 * Artist pages loaded recently, so "See all" doesn't load the page again. Kept in memory
 * only; a page that's gone (or the app restarted) is simply loaded again.
 */
final class ArtistPages {

    private static final LruCache<String, ArtistPage> PAGES = new LruCache<>(4);

    private ArtistPages() {
    }

    static void put(String artistId, ArtistPage page) {
        PAGES.put(artistId, page);
    }

    /** The page loaded for the artist, or null. */
    static ArtistPage get(String artistId) {
        return PAGES.get(artistId);
    }
}
