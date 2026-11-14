package com.ezvezdov.muzlib.core;

/** The step a track is in while it is downloaded. */
public enum Stage {
    DOWNLOADING,
    /** Converting the audio to the library's format (FFmpeg). */
    CONVERTING,
    /** Writing metadata, cover art and lyrics. */
    TAGGING,
    DONE
}
