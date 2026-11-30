package com.ezvezdov.muzlib.playback;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The HTTP headers each stream must be fetched with (see {@code AudioStream}), by address.
 * The player only gets the address, so {@link PlaybackService} looks the headers up here.
 */
public final class StreamHeaders {

    private static final Map<String, Map<String, String>> HEADERS = new ConcurrentHashMap<>();

    private StreamHeaders() {
    }

    public static void put(String url, Map<String, String> headers) {
        HEADERS.clear(); // only the current song's stream is needed
        HEADERS.put(url, Map.copyOf(headers));
    }

    static Map<String, String> get(String url) {
        Map<String, String> headers = HEADERS.get(url);
        return headers == null ? Map.of() : headers;
    }
}
