package com.ezvezdov.muzlib;

import android.app.Application;
import android.os.Environment;

import com.ezvezdov.muzlib.core.ExportingDownloader;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.python.ChaquopyMuzlibAdapter;
import com.ezvezdov.muzlib.storage.LibraryFolder;

import java.io.File;

/**
 * Composition root: the one place that picks the {@link MusicDownloader}
 * implementation. The rest of the app only sees the port.
 */
public class MuzlibApplication extends Application {

    private MusicDownloader downloader;
    private LibraryFolder libraryFolder;

    /** The process-wide downloader (the Python engine can only be started once per process). */
    public synchronized MusicDownloader downloader() {
        if (downloader == null) {
            // The engine works in app storage (it needs file paths); finished tracks
            // are then moved to the folder the user chose, if any
            File engineLibrary = appStorageLibrary();
            downloader = new ExportingDownloader(new ChaquopyMuzlibAdapter(this, engineLibrary), engineLibrary,
                    () -> libraryFolder().destination());
        }
        return downloader;
    }

    /** Where the user wants music. */
    public synchronized LibraryFolder libraryFolder() {
        if (libraryFolder == null) {
            libraryFolder = new LibraryFolder(this, appStorageLibrary());
        }
        return libraryFolder;
    }

    /** The library folder inside the app's own storage: needs no permission, removed on uninstall. */
    public File appStorageLibrary() {
        // App-specific storage needs no permission and is reachable over adb/USB
        return new File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Muzlib");
    }
}
