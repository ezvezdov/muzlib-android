package com.ezvezdov.muzlib.ui;

import java.util.regex.Pattern;

/**
 * Bigger copies of YouTube Music's pictures. Results come with small covers (about 120-226
 * px); YouTube Music serves its pictures from Google's image server, which scales them to any
 * size asked for in the address ("=w226-h226" → "=w1080-h1080"). Other addresses are kept.
 */
final class Pictures {

    private static final Pattern SIZE = Pattern.compile("=w\\d+-h\\d+");

    private Pictures() {
    }

    /** The picture at about {@code pixels} wide and high, if its server can scale it. */
    static String sized(String url, int pixels) {
        if (url == null || !SIZE.matcher(url).find()) {
            return url;
        }
        return SIZE.matcher(url).replaceFirst("=w" + pixels + "-h" + pixels);
    }

    /** For a page's big picture card. */
    static String large(String url) {
        return sized(url, 1080);
    }

    /** For a carousel cover. */
    static String medium(String url) {
        return sized(url, 544);
    }
}
