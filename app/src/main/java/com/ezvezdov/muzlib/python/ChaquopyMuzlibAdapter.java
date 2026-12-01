package com.ezvezdov.muzlib.python;

import android.content.Context;
import android.os.Looper;
import android.os.StrictMode;
import android.util.Log;

import com.chaquo.python.PyException;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import com.ezvezdov.muzlib.core.AlbumPage;
import com.ezvezdov.muzlib.core.ArtistPage;
import com.ezvezdov.muzlib.core.AudioFormat;
import com.ezvezdov.muzlib.core.AudioStream;
import com.ezvezdov.muzlib.core.CookieSource;
import com.ezvezdov.muzlib.core.DownloadListener;
import com.ezvezdov.muzlib.core.DownloadSummary;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.Ranked;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.ezvezdov.muzlib.core.SongPage;
import com.ezvezdov.muzlib.core.Stage;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * {@link MusicDownloader} backed by the Python muzlib core, running in the app's
 * process on the embedded Chaquopy interpreter. The only class that knows about
 * Python; everything Python-side goes through {@code muzlib_bridge.py}.
 *
 * <p>Java calls into Python from one thread only: calling the interpreter from two Java
 * threads deadlocked on the GIL (seen with Chaquopy 17.2 / Python 3.14), so callers on
 * other threads wait for their turn. Downloads don't hold that thread: the bridge runs each
 * one on a thread of its own, created in Python, which reports back through
 * {@link Callbacks} with plain values. So searches, links and track lists run while a song
 * downloads.
 */
public final class ChaquopyMuzlibAdapter implements MusicDownloader {

    private static final String TAG = "Muzlib";

    private final Context appContext;
    private final String libraryPath;
    private final ExecutorService pythonThread =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "muzlib-python"));
    private PyObject bridge;
    /** What the UI asked for; applied by the Python thread before its next call. */
    private volatile CookieSource wantedCookies = CookieSource.NONE;
    /** What the bridge currently uses (Python thread only); null until first applied. */
    private CookieSource appliedCookies;

    /** @param libraryDir folder the music library is stored in */
    public ChaquopyMuzlibAdapter(Context context, File libraryDir) {
        this.appContext = context.getApplicationContext();
        this.libraryPath = libraryDir.getAbsolutePath();
    }

    @Override
    public void prepare() throws MuzlibException {
        onPythonThread(this::bridge);
    }

    @Override
    public void setCookies(CookieSource source) {
        // Not on the Python thread: that would wait for a running download to finish
        wantedCookies = source;
    }

    /** Hands a changed cookie choice to the bridge. Python thread only. */
    private void applyCookies() throws MuzlibException {
        CookieSource wanted = wantedCookies;
        if (wanted.equals(appliedCookies)) {
            return;
        }
        String kind;
        String path = "";
        if (wanted instanceof CookieSource.FromFile fromFile) {
            kind = "FILE";
            path = fromFile.file().getAbsolutePath();
        } else if (wanted instanceof CookieSource.Included) {
            kind = "INCLUDED";
        } else {
            kind = "NONE";
        }
        call("set_cookies", kind, path);
        appliedCookies = wanted;
    }

    @Override
    public List<SearchResult> search(SearchType type, String artist, String title) throws MuzlibException {
        return onPythonThread(() -> doSearch(type, artist, title));
    }

    private List<SearchResult> doSearch(SearchType type, String artist, String title) throws MuzlibException {
        applyCookies();
        PyObject response = call("search", type.name(), artist, title == null ? "" : title);
        List<SearchResult> results = new ArrayList<>();
        for (PyObject item : response.callAttr("get", "results").asList()) {
            results.add(result(item, type));
        }
        return results;
    }

    @Override
    public List<SearchResult> searchAll(String query) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            List<SearchResult> results = new ArrayList<>();
            for (PyObject item : call("search_all", query).callAttr("get", "results").asList()) {
                results.add(result(item, SearchType.valueOf(item(item, "type"))));
            }
            return results;
        });
    }

    @Override
    public List<SearchResult> tracks(SearchResult result) throws MuzlibException {
        if (result.type() == SearchType.SONG) {
            return List.of(result);
        }
        return onPythonThread(() -> {
            applyCookies();
            List<SearchResult> tracks = new ArrayList<>();
            for (PyObject item : call("list_tracks", result.id()).callAttr("get", "results").asList()) {
                tracks.add(result(item, SearchType.SONG));
            }
            return tracks;
        });
    }

    @Override
    public AlbumPage albumPage(SearchResult album) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            PyObject response = call("album_page", album.id());
            List<SearchResult> songs = new ArrayList<>();
            for (PyObject item : response.callAttr("get", "results").asList()) {
                songs.add(result(item, SearchType.SONG));
            }
            List<SearchResult> artists = new ArrayList<>();
            PyObject found = response.callAttr("get", "artists");
            if (found != null) {
                for (PyObject item : found.asList()) {
                    artists.add(result(item, SearchType.ARTIST));
                }
            }
            return new AlbumPage(songs, number(response, "year"), artists);
        });
    }

    @Override
    public SongPage songPage(SearchResult song) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            PyObject response = call("song_page", song.id());
            PyObject album = response.callAttr("get", "album");
            List<SearchResult> artists = new ArrayList<>();
            for (PyObject item : response.callAttr("get", "artists").asList()) {
                artists.add(result(item, SearchType.ARTIST));
            }
            return new SongPage(album == null ? null : result(album, SearchType.ALBUM), artists);
        });
    }

    @Override
    public String artistPicture(SearchResult artist) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            return item(call("artist_picture", artist.id()), "thumbnail");
        });
    }

    @Override
    public AudioStream stream(SearchResult song) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            PyObject response = call("stream", song.id());
            Map<String, String> headers = new HashMap<>();
            for (Map.Entry<PyObject, PyObject> header : response.callAttr("get", "headers").asMap().entrySet()) {
                headers.put(header.getKey().toString(), header.getValue().toString());
            }
            return new AudioStream(item(response, "url"), headers, number(response, "duration"));
        });
    }

    @Override
    public ArtistPage artistPage(SearchResult artist) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            PyObject response = call("artist_page", artist.id());
            return new ArtistPage(ranked(response, "albums", SearchType.ALBUM),
                    ranked(response, "singles", SearchType.ALBUM), ranked(response, "songs", SearchType.SONG),
                    item(response, "image"));
        });
    }

    private static List<Ranked> ranked(PyObject response, String key, SearchType type) {
        List<Ranked> items = new ArrayList<>();
        for (PyObject item : response.callAttr("get", key).asList()) {
            items.add(new Ranked(result(item, type), number(item, "year"), number(item, "popularity")));
        }
        return items;
    }

    private static int number(PyObject dict, String key) {
        PyObject value = dict.callAttr("get", key);
        return value == null ? 0 : value.toInt();
    }

    private static SearchResult result(PyObject item, SearchType type) {
        return new SearchResult(item(item, "id"), type, item(item, "title"), item(item, "name"),
                item(item, "artists"), item(item, "album"), item(item, "thumbnail"),
                item(item, "info"), item(item, "link"));
    }

    @Override
    public SearchResult resolveLink(String link) throws MuzlibException {
        return onPythonThread(() -> {
            applyCookies();
            PyObject item = call("resolve_link", link).callAttr("get", "result");
            return result(item, SearchType.valueOf(item(item, "type")));
        });
    }

    @Override
    public DownloadSummary download(SearchResult result, AudioFormat format, DownloadListener listener)
            throws MuzlibException {
        checkNotMainThread();
        return doDownload(result, format, listener);
    }

    /**
     * Starts the download on the bridge's own Python thread, then waits (on the caller's
     * thread, not the Python one) until the bridge reports it finished.
     */
    private DownloadSummary doDownload(SearchResult result, AudioFormat format, DownloadListener listener)
            throws MuzlibException {
        Callbacks callbacks = new Callbacks(listener);
        onPythonThread(() -> {
            applyCookies();
            return call("start_download", result.id(), format.name(), callbacks);
        });
        try {
            return callbacks.result.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MuzlibException(MuzlibException.Kind.UNEXPECTED, "Interrupted", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof MuzlibException muzlibException) {
                throw muzlibException;
            }
            throw new MuzlibException(MuzlibException.Kind.UNEXPECTED, String.valueOf(e.getCause()), e.getCause());
        }
    }

    /** Runs {@code task} on the Python thread and waits for it, keeping its exceptions. */
    /**
     * Calls into the engine wait for the Python thread (a download can hold it for minutes),
     * so a call from the main thread would freeze the screen. Debug builds report it through
     * StrictMode (see MuzlibApplication); release builds carry on.
     */
    private static void checkNotMainThread() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            StrictMode.noteSlowCall("muzlib engine called on the main thread");
        }
    }

    private <T> T onPythonThread(Callable<T> task) throws MuzlibException {
        checkNotMainThread();
        try {
            return pythonThread.submit(task).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MuzlibException(MuzlibException.Kind.UNEXPECTED, "Interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MuzlibException muzlibException) {
                throw muzlibException;
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new MuzlibException(MuzlibException.Kind.UNEXPECTED, String.valueOf(cause), cause);
        }
    }

    /** Starts Python and the muzlib bridge on first use. Python thread only. */
    private PyObject bridge() throws MuzlibException {
        if (bridge != null) {
            return bridge;
        }
        try {
            if (!Python.isStarted()) {
                Python.start(new AndroidPlatform(appContext));
            }
            Python py = Python.getInstance();
            Log.i(TAG, py.getModule("android_env").callAttr("versions").toString());
            Log.i(TAG, py.getModule("android_env").callAttr("setup",
                    appContext.getApplicationInfo().nativeLibraryDir,
                    appContext.getFilesDir().getAbsolutePath()).toString());
            bridge = py.getModule("muzlib_bridge").callAttr("Bridge", libraryPath);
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
            case "connection":
                return MuzlibException.Kind.CONNECTION;
            case "invalid_link":
                return MuzlibException.Kind.INVALID_LINK;
            case "unsupported_link":
                return MuzlibException.Kind.UNSUPPORTED_LINK;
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
        /** Completed by {@link #finished}. */
        final CompletableFuture<DownloadSummary> result = new CompletableFuture<>();

        Callbacks(DownloadListener listener) {
            this.listener = listener;
        }

        /** The download is over: its counts, or the kind and message of its error ("" if none). */
        public void finished(int downloaded, int skipped, int failed, boolean cancelled,
                             String errorKind, String errorMessage) {
            if (errorKind.isEmpty()) {
                result.complete(new DownloadSummary(downloaded, skipped, failed, cancelled));
            } else {
                result.completeExceptionally(new MuzlibException(kind(errorKind), errorMessage));
            }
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

        public boolean isCancelled() {
            return listener.isCancelled();
        }
    }
}
