package com.ezvezdov.muzlib.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Optional;

public class LinksTest {

    private static final String SONG = "https://music.youtube.com/watch?v=4D7u5KF7SP8&si=abc";

    @Test
    public void findsTheLinkInSharedText() {
        assertEquals(Optional.of(SONG), Links.find(SONG));
        assertEquals(Optional.of(SONG), Links.find("Get Lucky - Daft Punk\n" + SONG));
        assertEquals(Optional.of(SONG), Links.find("Listen: " + SONG + "."));
        assertEquals(Optional.of("https://youtu.be/5NV6Rdv1a3I"), Links.find("(https://youtu.be/5NV6Rdv1a3I)"));
    }

    @Test
    public void findsLinksWithoutScheme() {
        assertEquals(Optional.of("music.youtube.com/watch?v=4D7u5KF7SP8"),
                Links.find("music.youtube.com/watch?v=4D7u5KF7SP8"));
        assertEquals(Optional.of("youtu.be/5NV6Rdv1a3I"), Links.find("youtu.be/5NV6Rdv1a3I"));
    }

    @Test
    public void searchTermsAreNotLinks() {
        assertEquals(Optional.empty(), Links.find("daft punk get lucky"));
        assertEquals(Optional.empty(), Links.find("AC/DC"));
        assertEquals(Optional.empty(), Links.find("someone@example.com"));
        assertEquals(Optional.empty(), Links.find("Vol. 2/3"));
        assertEquals(Optional.empty(), Links.find(""));
        assertEquals(Optional.empty(), Links.find(null));
    }

    @Test
    public void isLinkOnlyForTextThatIsJustALink() {
        assertTrue(Links.isLink(SONG));
        assertTrue(Links.isLink("  " + SONG + "  "));
        assertTrue(Links.isLink("https://open.spotify.com/track/x")); // a link, even if muzlib can't use it
        assertFalse(Links.isLink("Get Lucky " + SONG));
        assertFalse(Links.isLink("daft punk"));
        assertFalse(Links.isLink(null));
    }
}
