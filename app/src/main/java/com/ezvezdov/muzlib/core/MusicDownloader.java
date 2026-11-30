package com.ezvezdov.muzlib.core;

import java.util.List;

/**
 * Port to the music download engine: finds music and downloads it, with metadata,
 * into the user's library.
 *
 * <p>Methods block until the work is done (searching takes seconds, downloading an
 * album minutes), so they must not be called on the main thread. Implementations
 * are not required to support concurrent calls.
 */
public interface MusicDownloader {

    /**
     * Starts the engine ahead of time, so the first search doesn't pay for it.
     * Optional: the other methods prepare the engine themselves when needed.
     */
    default void prepare() throws MuzlibException {
    }

    /**
     * Chooses the cookies sent to YouTube. Returns immediately; the choice applies from
     * the next search or download (a download already running keeps its cookies).
     */
    void setCookies(CookieSource source);

    /**
     * Searches for music.
     *
     * @param type   what to search for
     * @param artist the artist's name (recommended for every type)
     * @param title  the song or album title; ignored for {@link SearchType#ARTIST}
     * @return the matches, best first; empty if nothing was found
     */
    List<SearchResult> search(SearchType type, String artist, String title) throws MuzlibException;

    /**
     * Searches songs, albums and artists at once.
     *
     * @param query free-text search terms
     * @return the matches, best first, mixing types (each result's {@link SearchResult#type()}
     *         says what it is); empty if nothing was found
     */
    List<SearchResult> searchAll(String query) throws MuzlibException;

    /**
     * Lists the songs a result covers: an album's tracks, an artist's discography, or the
     * song itself. Doesn't download anything.
     *
     * @param result a result returned by this instance
     * @return songs ({@link SearchType#SONG} results) that can be downloaded one by one
     */
    List<SearchResult> tracks(SearchResult result) throws MuzlibException;

    /**
     * Loads an album page: its songs and release year.
     *
     * @param album an {@link SearchType#ALBUM} result returned by this instance
     */
    AlbumPage albumPage(SearchResult album) throws MuzlibException;

    /**
     * Finds a song's album and artists, so their pages can be opened.
     *
     * @param song a {@link SearchType#SONG} result returned by this instance
     */
    SongPage songPage(SearchResult song) throws MuzlibException;

    /**
     * Finds a small photo of an artist that has none (e.g. one from {@link #songPage}).
     *
     * @param artist a {@link SearchType#ARTIST} result returned by this instance
     * @return the photo's URL, or empty if there is none
     */
    String artistPicture(SearchResult artist) throws MuzlibException;

    /**
     * Finds where to stream a song from, to play it without downloading it.
     *
     * @param song a {@link SearchType#SONG} result returned by this instance
     */
    AudioStream stream(SearchResult song) throws MuzlibException;

    /**
     * Loads an artist page: their albums and singles (see {@link ReleaseSort}) and songs.
     *
     * @param artist an {@link SearchType#ARTIST} result returned by this instance
     * @return releases as {@link SearchType#ALBUM} results, with {@link SearchResult#info()}
     *         like "EP • 2013" for albums and "2013" for singles, and the artist's songs
     */
    ArtistPage artistPage(SearchResult artist) throws MuzlibException;

    /**
     * Looks up what a link points to (a song, an album or an artist), so it can be
     * downloaded like a search result.
     *
     * @param link a YouTube Music or YouTube link, e.g. from {@link Links#find}
     * @return the song, album or artist; its {@link SearchResult#type()} says which
     * @throws MuzlibException {@link MuzlibException.Kind#UNSUPPORTED_LINK} for a playlist,
     *                         {@link MuzlibException.Kind#INVALID_LINK} for any other link
     *                         that isn't a song, album or artist, or points to nothing
     */
    SearchResult resolveLink(String link) throws MuzlibException;

    /**
     * Downloads every track of a search result (one song, an album, or an artist's
     * discography). A track that fails is reported to the listener and skipped; it
     * doesn't stop the remaining tracks.
     *
     * @param result   a result returned by {@link #search}, {@link #searchAll} or
     *                 {@link #resolveLink} on this instance
     * @param format   the format to save the tracks in
     * @param listener receives progress, called on the calling thread; can cancel the
     *                 download, which then stops as soon as the engine can (part-way
     *                 through a track, or before the next one)
     */
    DownloadSummary download(SearchResult result, AudioFormat format, DownloadListener listener)
            throws MuzlibException;
}
