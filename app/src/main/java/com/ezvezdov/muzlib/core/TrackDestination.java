package com.ezvezdov.muzlib.core;

import java.io.File;
import java.io.IOException;

/**
 * Port to where finished tracks are kept, when that isn't the engine's own folder
 * (for example a folder the user granted access to).
 */
public interface TrackDestination {

    /**
     * Stores a copy of {@code track}.
     *
     * @param track        the finished file in the engine's folder
     * @param relativePath where it goes inside the destination ("Artist/[2001] Album/1. Song.opus")
     * @return where the track now is (a path or URI), for opening it later
     */
    String save(File track, String relativePath) throws IOException;
}
