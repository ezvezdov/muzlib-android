package com.ezvezdov.muzlib.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the Netscape cookies-file format that yt-dlp uses
 * (one cookie per line: domain, subdomains flag, path, secure flag, expiry, name, value).
 */
public final class NetscapeCookies {

    public static final String HEADER = "# Netscape HTTP Cookie File";
    /** Lines with this prefix are HttpOnly cookies, not comments. */
    private static final String HTTP_ONLY_PREFIX = "#HttpOnly_";
    /** Cookies that only exist when a Google account is signed in. */
    private static final List<String> SIGNED_IN_COOKIES = List.of("SAPISID", "__Secure-3PAPISID", "SID");

    /** One cookie from a file. */
    public record Cookie(String domain, String name, String value) {
    }

    private NetscapeCookies() {
    }

    /** Parses a cookies file, skipping comments and malformed lines. */
    public static List<Cookie> parse(String content) {
        List<Cookie> cookies = new ArrayList<>();
        for (String raw : content.split("\r?\n")) {
            String line = raw.startsWith(HTTP_ONLY_PREFIX) ? raw.substring(HTTP_ONLY_PREFIX.length()) : raw;
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            if (fields.length == 7 && !fields[0].isEmpty() && !fields[5].isEmpty()) {
                cookies.add(new Cookie(fields[0], fields[5], fields[6]));
            }
        }
        return cookies;
    }

    /** The cookies that would be sent to YouTube. */
    public static List<Cookie> youtubeCookies(String content) {
        List<Cookie> result = new ArrayList<>();
        for (Cookie cookie : parse(content)) {
            String domain = cookie.domain().startsWith(".") ? cookie.domain().substring(1) : cookie.domain();
            if (domain.equals("youtube.com") || domain.endsWith(".youtube.com")) {
                result.add(cookie);
            }
        }
        return result;
    }

    /** Whether the file holds a signed-in session (rather than only anonymous visitor cookies). */
    public static boolean isSignedIn(String content) {
        for (Cookie cookie : youtubeCookies(content)) {
            if (SIGNED_IN_COOKIES.contains(cookie.name())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Converts a browser {@code Cookie:} header ("a=1; b=2"), which carries no domain or
     * expiry, into a cookies file. Every cookie is written for {@code domain} and its
     * subdomains, secure, and valid until {@code expiresEpochSeconds}.
     */
    public static String fromCookieHeader(String header, String domain, long expiresEpochSeconds) {
        StringBuilder file = new StringBuilder(HEADER).append('\n');
        if (header == null) {
            return file.toString();
        }
        String fileDomain = domain.startsWith(".") ? domain : "." + domain;
        for (String part : header.split(";")) {
            String pair = part.trim();
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            String name = pair.substring(0, equals);
            String value = pair.substring(equals + 1);
            file.append(fileDomain).append("\tTRUE\t/\tTRUE\t").append(expiresEpochSeconds)
                    .append('\t').append(name).append('\t').append(value).append('\n');
        }
        return file.toString();
    }
}
