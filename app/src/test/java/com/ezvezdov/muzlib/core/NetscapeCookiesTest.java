package com.ezvezdov.muzlib.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class NetscapeCookiesTest {

    private static final String FILE = String.join("\n",
            "# Netscape HTTP Cookie File",
            "# a comment",
            ".youtube.com\tTRUE\t/\tTRUE\t1900000000\tVISITOR_INFO1_LIVE\tabc",
            "#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t1900000000\tSAPISID\tsecret",
            ".google.com\tTRUE\t/\tTRUE\t1900000000\tNID\tg",
            "not a cookie line",
            "");

    @Test
    public void parsesCookiesIncludingHttpOnlyAndSkipsJunk() {
        List<NetscapeCookies.Cookie> cookies = NetscapeCookies.parse(FILE);
        assertEquals(3, cookies.size());
        assertEquals(new NetscapeCookies.Cookie(".youtube.com", "SAPISID", "secret"), cookies.get(1));
    }

    @Test
    public void keepsOnlyYoutubeCookies() {
        assertEquals(2, NetscapeCookies.youtubeCookies(FILE).size());
        assertTrue(NetscapeCookies.youtubeCookies(".notyoutube.com\tTRUE\t/\tTRUE\t0\tA\tb").isEmpty());
        assertEquals(1, NetscapeCookies.youtubeCookies("music.youtube.com\tFALSE\t/\tTRUE\t0\tA\tb").size());
    }

    @Test
    public void detectsSignedInSessions() {
        assertTrue(NetscapeCookies.isSignedIn(FILE));
        assertFalse(NetscapeCookies.isSignedIn(".youtube.com\tTRUE\t/\tTRUE\t0\tYSC\tx"));
    }

    @Test
    public void convertsCookieHeaderToFile() {
        String file = NetscapeCookies.fromCookieHeader("YSC=x; SAPISID=a=b ; broken", "youtube.com", 123);
        List<NetscapeCookies.Cookie> cookies = NetscapeCookies.parse(file);
        assertTrue(file.startsWith(NetscapeCookies.HEADER));
        assertEquals(2, cookies.size());
        // Values may contain '='
        assertEquals(new NetscapeCookies.Cookie(".youtube.com", "SAPISID", "a=b"), cookies.get(1));
        assertTrue(NetscapeCookies.isSignedIn(file));
    }

    @Test
    public void emptyHeaderGivesEmptyFile() {
        assertTrue(NetscapeCookies.parse(NetscapeCookies.fromCookieHeader(null, "youtube.com", 0)).isEmpty());
    }
}
