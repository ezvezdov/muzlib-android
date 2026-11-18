package com.ezvezdov.muzlib.core;

import java.io.File;

/** Which cookies the engine sends to YouTube. */
public sealed interface CookieSource permits CookieSource.None, CookieSource.Included, CookieSource.FromFile {

    /** No cookies: anonymous access, which is enough for most music. */
    record None() implements CookieSource {
    }

    /** The cookies file shipped with the engine. */
    record Included() implements CookieSource {
    }

    /** A Netscape-format cookies file, from the user's own sign-in or import. */
    record FromFile(File file) implements CookieSource {
    }

    CookieSource NONE = new None();
    CookieSource INCLUDED = new Included();
}
