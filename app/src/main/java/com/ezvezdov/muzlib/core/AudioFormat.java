package com.ezvezdov.muzlib.core;

import java.util.Locale;

/** File format tracks are saved in. */
public enum AudioFormat {
    M4A,
    OPUS,
    MP3;

    /** The file extension, e.g. ".m4a". */
    public String extension() {
        return "." + name().toLowerCase(Locale.ROOT);
    }
}
