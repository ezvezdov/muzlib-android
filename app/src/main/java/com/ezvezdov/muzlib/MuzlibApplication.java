package com.ezvezdov.muzlib;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.os.StrictMode;
import android.os.Environment;

import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.ExportingDownloader;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.python.ChaquopyMuzlibAdapter;
import com.ezvezdov.muzlib.storage.JsonQueueStore;
import com.ezvezdov.muzlib.storage.LibraryFolder;
import com.ezvezdov.muzlib.ui.Preferences;
import com.ezvezdov.muzlib.work.DownloadWorker;

import java.io.File;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * Composition root: the one place that picks the {@link MusicDownloader}
 * implementation. The rest of the app only sees the port.
 */
public class MuzlibApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            // Debug builds log any network access or slow call on the main thread, to check
            // that the UI never waits for the engine (see docs/evaluation-week4.md)
            StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
                    .detectNetwork()
                    .detectCustomSlowCalls()
                    .penaltyLog()
                    .build());
        }
    }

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
            // The cookie choice, also when the app is started in the background for downloads
            downloader.setCookies(new Preferences(this).cookieSource());
        }
        return downloader;
    }

    /**
     * The download queue. It belongs to the app rather than a screen, so downloads go on
     * while the screen is recreated (rotation, dark mode) or left with Back. While it has
     * work, a {@link DownloadWorker} keeps the app running in the background; what's left is
     * saved, so a new process (e.g. the worker restarted after Android ended the app) picks
     * it up again.
     */
    public synchronized DownloadQueue downloadQueue() {
        if (downloadQueue == null) {
            downloadQueue = new DownloadQueue(downloader(),
                    Executors.newSingleThreadExecutor(r -> new Thread(r, "muzlib-downloads")),
                    Executors.newSingleThreadExecutor(r -> new Thread(r, "muzlib-track-lists")));
            downloadQueue.restoreFrom(new JsonQueueStore(new File(getFilesDir(), "download-queue.json")));
            downloadQueue.addListener(new DownloadQueue.Listener() {
                private boolean hadWork;

                @Override
                public void onQueueChanged(List<DownloadQueue.Item> items) {
                    boolean hasWork = false;
                    for (DownloadQueue.Item item : items) {
                        hasWork |= !item.state().finished();
                    }
                    if (hasWork && !hadWork) {
                        DownloadWorker.start(MuzlibApplication.this);
                    }
                    hadWork = hasWork;
                }
            });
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
