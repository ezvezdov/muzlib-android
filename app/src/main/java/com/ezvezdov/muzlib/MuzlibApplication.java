package com.ezvezdov.muzlib;

import android.app.Application;
import android.os.Environment;

import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.python.ChaquopyMuzlibAdapter;

import java.io.File;

/**
 * Composition root: the one place that picks the {@link MusicDownloader}
 * implementation. The rest of the app only sees the port.
 */
public class MuzlibApplication extends Application {

    private MusicDownloader downloader;

    /** The process-wide downloader (the Python engine can only be started once per process). */
    public synchronized MusicDownloader downloader() {
        if (downloader == null) {
            downloader = new ChaquopyMuzlibAdapter(this, libraryDir());
        }
        return downloader;
    }

    /** Where the music library is stored. */
    public File libraryDir() {
        // App-specific storage needs no permission and is reachable over adb/USB
        return new File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Muzlib");
    }
}
