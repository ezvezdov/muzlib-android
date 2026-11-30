package com.ezvezdov.muzlib.core;

/** A search or download could not be carried out. */
public class MuzlibException extends Exception {

    /** Why the operation failed, so callers can react without parsing messages. */
    public enum Kind {
        /** The music library folder can't be created or read. */
        LIBRARY,
        /** The music service answered with an error (e.g. the song isn't available). */
        SERVICE,
        /** The music service couldn't be reached (no connection); worth trying again later. */
        CONNECTION,
        /** A link isn't a song, album or artist link, or nothing exists at it. */
        INVALID_LINK,
        /** A link to something that can't be downloaded yet, e.g. a playlist. */
        UNSUPPORTED_LINK,
        /** A bug or an environment problem (e.g. the engine failed to start). */
        UNEXPECTED
    }

    private final Kind kind;

    public MuzlibException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public MuzlibException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
