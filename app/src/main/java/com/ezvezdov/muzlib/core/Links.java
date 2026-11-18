package com.ezvezdov.muzlib.core;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds web links in text typed into the search field or shared from another app.
 *
 * <p>Only tells links apart from search terms; whether a link points to a song, album
 * or artist is decided by {@link MusicDownloader#resolveLink}, which knows the service.
 */
public final class Links {

    /** "https://…", or a bare "host.domain/…" as pasted from an address bar. */
    private static final Pattern LINK = Pattern.compile(
            "(?i)\\bhttps?://\\S+|(?<![\\w@.-])(?:[a-z0-9-]+\\.)+[a-z]{2,}/\\S*");

    private Links() {
    }

    /**
     * The first link in {@code text}, e.g. the one in "Listen to this: https://…".
     * Trailing punctuation that is rarely part of a link (".", ",", ")", …) is dropped.
     */
    public static Optional<String> find(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = LINK.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String link = matcher.group().replaceAll("[.,;:!?)\\]'\"»”]+$", "");
        return Optional.of(link);
    }

    /** True if {@code text} is just a link (surrounding spaces allowed), not search terms. */
    public static boolean isLink(String text) {
        return text != null && find(text).map(link -> link.equals(text.trim())).orElse(false);
    }
}
