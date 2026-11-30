package com.ezvezdov.muzlib.core;

import java.util.Map;

/**
 * Where to stream a song's audio from (see {@link MusicDownloader#stream}).
 *
 * @param url             the audio's address; it expires after a few hours
 * @param headers         HTTP headers to fetch it with
 * @param durationSeconds the song's length, or 0 if unknown
 */
public record AudioStream(String url, Map<String, String> headers, int durationSeconds) {
}
