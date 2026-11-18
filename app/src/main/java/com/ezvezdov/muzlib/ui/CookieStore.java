package com.ezvezdov.muzlib.ui;

import android.content.Context;

import com.ezvezdov.muzlib.core.NetscapeCookies;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The user's own cookies file (from signing in or an import), kept in private app
 * storage and excluded from backups (see res/xml/backup_rules.xml).
 */
final class CookieStore {

    /** Imports bigger than this aren't cookies files. */
    static final int MAX_SIZE = 1024 * 1024;

    private final File file;

    CookieStore(Context context) {
        file = new File(new File(context.getFilesDir(), "cookies"), "user.txt");
    }

    File file() {
        return file;
    }

    boolean exists() {
        return file.isFile();
    }

    /** Whether the saved file holds a signed-in account. */
    boolean isSignedIn() {
        try {
            return exists() && NetscapeCookies.isSignedIn(read());
        } catch (IOException e) {
            return false;
        }
    }

    String read() throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * Saves {@code content} after checking it holds YouTube cookies.
     *
     * @throws IllegalArgumentException if it doesn't
     */
    void save(String content) throws IOException {
        if (NetscapeCookies.youtubeCookies(content).isEmpty()) {
            throw new IllegalArgumentException("no YouTube cookies");
        }
        File dir = file.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Can't create " + dir);
        }
        // Write then rename, so a failed write never leaves half a file in use
        File temp = new File(dir, "user.txt.tmp");
        Files.write(temp.toPath(), content.getBytes(StandardCharsets.UTF_8));
        if (!temp.renameTo(file)) {
            throw new IOException("Can't save " + file);
        }
    }

    void delete() {
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
