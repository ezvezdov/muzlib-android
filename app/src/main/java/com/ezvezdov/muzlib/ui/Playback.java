package com.ezvezdov.muzlib.ui;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.AudioStream;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.playback.PlaybackService;
import com.ezvezdov.muzlib.playback.StreamHeaders;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Streaming songs, app-wide: finds a song's stream ({@link MusicDownloader#stream}) and has
 * the {@link PlaybackService} play it, through a MediaController. The song window shows and
 * controls it ({@link SongPlayer}), as do the media notification and lock screen while it's
 * open. Main thread only.
 */
final class Playback {

    /** Told when the song, or whether it's loading, playing or failed, changes. */
    interface Listener {
        void onPlaybackChanged();
    }

    /** Stream addresses last a few hours; found ones are reused for this long. */
    private static final long STREAM_FRESH_MS = 60 * 60 * 1000;
    private static final int STREAMS_KEPT = 10;

    // Holds only the application context, which lives as long as the process
    @SuppressLint("StaticFieldLeak")
    private static Playback instance;

    static Playback get(Context context) {
        if (instance == null) {
            instance = new Playback(context.getApplicationContext());
        }
        return instance;
    }

    private final Context context;
    private final MusicDownloader downloader;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    /** Streams found or being found, by song ID, oldest first (see {@link #prefetch}). */
    private final Map<String, Found> streams = new LinkedHashMap<>();
    private ListenableFuture<MediaController> connecting;
    private MediaController controller;
    private SearchResult song;
    /** Finding the stream (before the player buffers it). */
    private boolean finding;
    private String error;
    private long durationMs;
    /** Where to go on from after an error (e.g. an expired stream). */
    private long resumeAtMs;
    /** Incremented by every play(); streams found for older ones are ignored. */
    private int request;

    private Playback(Context context) {
        this.context = context;
        downloader = ((MuzlibApplication) context).downloader();
    }

    void addListener(Listener listener) {
        listeners.add(listener);
    }

    void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    /** A stream lookup and when it started. */
    private record Found(CompletableFuture<AudioStream> stream, long sinceMs) {
    }

    /**
     * Starts finding {@code song}'s stream in the background, so Play can start at once (the
     * song window does this when it opens). Does nothing if it's found or being found.
     */
    void prefetch(SearchResult song) {
        lookup(song);
    }

    private CompletableFuture<AudioStream> lookup(SearchResult song) {
        long now = System.currentTimeMillis();
        for (Iterator<Found> it = streams.values().iterator(); it.hasNext(); ) {
            if (now - it.next().sinceMs() > STREAM_FRESH_MS) {
                it.remove();
            }
        }
        Found found = streams.get(song.id());
        if (found == null) {
            CompletableFuture<AudioStream> stream = new CompletableFuture<>();
            worker.execute(() -> {
                try {
                    stream.complete(downloader.stream(song));
                } catch (MuzlibException e) {
                    stream.completeExceptionally(e);
                }
            });
            found = new Found(stream, now);
            streams.put(song.id(), found);
            if (streams.size() > STREAMS_KEPT) {
                streams.remove(streams.keySet().iterator().next());
            }
        }
        return found.stream();
    }

    /** Streams {@code song} from the start. */
    void play(SearchResult song) {
        play(song, 0);
    }

    private void play(SearchResult next, long startMs) {
        song = next;
        finding = true;
        error = null;
        durationMs = 0;
        int current = ++request;
        withController(MediaController::pause);
        changed();
        lookup(next).whenComplete((stream, failure) -> main.post(() -> {
            if (failure != null) {
                streams.remove(next.id()); // try again next time
            }
            if (current != request) {
                return;
            }
            if (failure != null) {
                finding = false;
                error = context.getString(R.string.play_failed);
                resumeAtMs = startMs;
                changed();
            } else {
                start(stream, startMs, current);
            }
        }));
    }

    private void start(AudioStream stream, long startMs, int current) {
        StreamHeaders.put(stream.url(), stream.headers());
        durationMs = stream.durationSeconds() * 1000L;
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .setTitle(song.name())
                .setArtist(song.artists());
        if (!song.album().isEmpty()) {
            metadata.setAlbumTitle(song.album());
        }
        if (!song.thumbnailUrl().isEmpty()) {
            metadata.setArtworkUri(Uri.parse(Pictures.large(song.thumbnailUrl())));
        }
        MediaItem item = new MediaItem.Builder()
                .setUri(stream.url())
                .setMediaId(song.id())
                .setMediaMetadata(metadata.build())
                .build();
        withController(player -> {
            if (current != request) {
                return; // stopped, or another song, while connecting to the player
            }
            player.setMediaItem(item, startMs);
            player.prepare();
            player.play();
            finding = false;
            changed();
        });
    }

    /** Play or pause; after an error, finds the stream again and goes on where it stopped. */
    void toggle() {
        if (song == null || finding) {
            return;
        }
        if (error != null) {
            streams.remove(song.id()); // e.g. the address expired: find a new one
            play(song, resumeAtMs);
            return;
        }
        withController(player -> {
            if (player.isPlaying()) {
                player.pause();
            } else {
                if (player.getPlaybackState() == Player.STATE_ENDED) {
                    player.seekTo(0);
                }
                player.play();
            }
        });
    }

    void seekTo(long positionMs) {
        withController(player -> player.seekTo(positionMs));
    }

    /** Stops and forgets the song (the song window closed). */
    void stop() {
        request++;
        song = null;
        finding = false;
        error = null;
        if (controller != null) {
            controller.stop();
            controller.clearMediaItems();
        }
        changed();
    }

    SearchResult song() {
        return song;
    }

    /** Finding the stream or buffering it. */
    boolean loading() {
        return finding || (controller != null && error == null
                && controller.getPlaybackState() == Player.STATE_BUFFERING);
    }

    boolean playing() {
        return controller != null && controller.isPlaying();
    }

    /** Why the song can't play, or null. */
    String error() {
        return error;
    }

    long positionMs() {
        return controller == null || finding ? 0 : Math.max(0, controller.getCurrentPosition());
    }

    long durationMs() {
        long known = controller == null || finding ? 0 : controller.getDuration();
        return known > 0 ? known : durationMs;
    }

    /** Runs {@code action} once connected to the service (connecting first if needed). */
    private void withController(Consumer<MediaController> action) {
        if (controller != null) {
            action.accept(controller);
            return;
        }
        if (connecting == null) {
            SessionToken token = new SessionToken(context, new ComponentName(context, PlaybackService.class));
            connecting = new MediaController.Builder(context, token).buildAsync();
        }
        ListenableFuture<MediaController> future = connecting;
        future.addListener(() -> {
            if (controller == null) {
                try {
                    controller = future.get();
                } catch (Exception e) {
                    connecting = null;
                    error = context.getString(R.string.play_failed);
                    changed();
                    return;
                }
                controller.addListener(new Player.Listener() {
                    @Override
                    public void onEvents(Player player, Player.Events events) {
                        changed();
                    }

                    @Override
                    public void onPlayerError(PlaybackException e) {
                        // E.g. the stream's address expired while paused
                        resumeAtMs = Math.max(0, controller.getCurrentPosition());
                        error = context.getString(R.string.play_failed);
                    }
                });
            }
            action.accept(controller);
        }, ContextCompat.getMainExecutor(context));
    }

    private void changed() {
        for (Listener listener : new ArrayList<>(listeners)) {
            listener.onPlaybackChanged();
        }
    }
}
