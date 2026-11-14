package com.ezvezdov.muzlib.python;

import android.content.Context;
import android.util.Log;

import com.chaquo.python.PyException;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import com.ezvezdov.muzlib.core.DownloadListener;
import com.ezvezdov.muzlib.core.DownloadSummary;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.ezvezdov.muzlib.core.Stage;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link MusicDownloader} backed by the Python muzlib core, running in the app's
 * process on the embedded Chaquopy interpreter. The only class that knows about
 * Python; everything Python-side goes through {@code muzlib_bridge.py}.
 */
public final class ChaquopyMuzlibAdapter implements MusicDownloader {

    private static final String TAG = "Muzlib";

    private final Context appContext;
    private final String libraryPath;
    private final String audioFormat;
    private PyObject bridge;

    /**
     * @param libraryDir  folder the music library is stored in
     * @param audioFormat "opus", "m4a" or "mp3"
     */
    public ChaquopyMuzlibAdapter(Context context, File libraryDir, String audioFormat) {
        this.appContext = context.getApplicationContext();
        this.libraryPath = libraryDir.getAbsolutePath();
        this.audioFormat = audioFormat;
    }

    @Override
    public void prepare() throws MuzlibException {
        bridge();
    }

    @Override
    public List<SearchResult> search(SearchType type, String artist, String title) throws MuzlibException {
        PyObject response = call("search", type.name(), artist, title == null ? "" : title);
        List<SearchResult> results = new ArrayList<>();
        for (PyObject item : response.callAttr("get", "results").asList()) {
            results.add(new SearchResult(item(item, "id"), type, item(item, "title")));
        }
        return results;
    }

    @Override
    public DownloadSummary download(SearchResult result, DownloadListener listener) throws MuzlibException {
        PyObject counts = call("download", result.id(), new Callbacks(listener));
        return new DownloadSummary(
                counts.callAttr("get", "downloaded").toInt(),
                counts.callAttr("get", "skipped").toInt(),
                counts.callAttr("get", "failed").toInt());
    }

    /** Starts Python and the muzlib bridge on first use. */
    private synchronized PyObject bridge() throws MuzlibException {
        if (bridge != null) {
            return bridge;
        }
        try {
            if (!Python.isStarted()) {
                Python.start(new AndroidPlatform(appContext));
            }
            Python py = Python.getInstance();
            Log.i(TAG, py.getModule("smoke").callAttr("versions").toString());
            Log.i(TAG, py.getModule("android_env").callAttr("setup",
                    appContext.getApplicationInfo().nativeLibraryDir,
                    appContext.getFilesDir().getAbsolutePath()).toString());
            bridge = py.getModule("muzlib_bridge").callAttr("Bridge", libraryPath, audioFormat);
            return bridge;
        } catch (PyException e) {
            throw new MuzlibException(MuzlibException.Kind.UNEXPECTED,
                    "Could not start the download engine: " + e.getMessage(), e);
        }
    }

    /** Calls a bridge method and turns its error dicts into {@link MuzlibException}s. */
    private PyObject call(String method, Object... args) throws MuzlibException {
        PyObject response;
        try {
            response = bridge().callAttr(method, args);
        } catch (PyException e) {
            // The bridge returns its errors; an exception here is a bug in it
            throw new MuzlibException(MuzlibException.Kind.UNEXPECTED, e.getMessage(), e);
        }
        PyObject error = response.callAttr("get", "error");
        if (error != null) {
            throw new MuzlibException(kind(error.toString()), item(response, "message"));
        }
        return response;
    }

    private static MuzlibException.Kind kind(String error) {
        switch (error) {
            case "library":
                return MuzlibException.Kind.LIBRARY;
            case "service":
                return MuzlibException.Kind.SERVICE;
            default:
                return MuzlibException.Kind.UNEXPECTED;
        }
    }

    private static String item(PyObject dict, String key) {
        PyObject value = dict.callAttr("get", key);
        return value == null ? "" : value.toString();
    }

    /**
     * Called from Python with plain values; forwards them to the listener as domain types.
     * Public because Chaquopy calls it by reflection (see keepRules/rules.keep).
     */
    public static final class Callbacks {
        private final DownloadListener listener;

        Callbacks(DownloadListener listener) {
            this.listener = listener;
        }

        public void trackStarted(String title, int index, int total) {
            listener.onTrackStarted(title, index, total);
        }

        public void progress(String stage, long downloadedBytes, long totalBytes) {
            listener.onProgress(Stage.valueOf(stage), downloadedBytes, totalBytes);
        }

        public void trackDownloaded(String title, String path) {
            listener.onTrackDownloaded(title, path);
        }

        public void trackSkipped(String title) {
            listener.onTrackSkipped(title);
        }

        public void trackFailed(String title, String reason) {
            listener.onTrackFailed(title, reason);
        }
    }
}
