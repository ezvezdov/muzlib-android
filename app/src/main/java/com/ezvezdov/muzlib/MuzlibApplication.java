package com.ezvezdov.muzlib;

import android.app.Application;
import android.os.Environment;

import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.ExportingDownloader;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.python.ChaquopyMuzlibAdapter;
import com.ezvezdov.muzlib.storage.LibraryFolder;

import java.io.File;
import java.util.concurrent.Executors;

/**
 * Composition root: the one place that picks the {@link MusicDownloader}
 * implementation. The rest of the app only sees the port.
 */
public class MuzlibApplication extends Application {

    private MusicDownloader downloader;
    private DownloadQueue downloadQueue;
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
    /**
     * The download queue. It belongs to the app rather than a screen, so downloads go on
     * while the screen is recreated (rotation, dark mode) or left with Back.
     */
    public synchronized DownloadQueue downloadQueue() {
        if (downloadQueue == null) {
            downloadQueue = new DownloadQueue(downloader(),
                    Executors.newSingleThreadExecutor(r -> new Thread(r, "muzlib-downloads")),
                    Executors.newSingleThreadExecutor(r -> new Thread(r, "muzlib-track-lists")));
        }
        return downloadQueue;
    }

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
