package com.ezvezdov.muzlib.playback;

import android.app.PendingIntent;
import android.content.Intent;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

import com.ezvezdov.muzlib.ui.MainActivity;

import java.util.Map;

/**
 * Plays streamed songs: an ExoPlayer in a media session, so music goes on in the background
 * with the system's media notification and lock-screen controls. The app drives it through
 * a MediaController (see {@code ui.Playback}).
 */
@OptIn(markerClass = UnstableApi.class)
public class PlaybackService extends MediaSessionService {

    private MediaSession session;

    @Override
    public void onCreate() {
        super.onCreate();
        // Each stream is fetched with the headers yt-dlp gave for it
        DataSource.Factory http = new DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true);
        DataSource.Factory streams = new ResolvingDataSource.Factory(http, spec -> {
            Map<String, String> headers = StreamHeaders.get(spec.uri.toString());
            return headers.isEmpty() ? spec : spec.withAdditionalHeaders(headers);
        });
        ExoPlayer player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(streams))
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true) // pauses for calls and other players
                .setHandleAudioBecomingNoisy(true) // pauses when headphones are unplugged
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        PendingIntent openApp = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaSession.Builder(this, player).setSessionActivity(openApp).build();
    }

    @Override
    public MediaSession onGetSession(MediaSession.ControllerInfo controller) {
        return session;
    }

    /** Swiping the app away stops the music unless it's playing. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Player player = session.getPlayer();
        if (!player.getPlayWhenReady() || player.getMediaItemCount() == 0) {
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        session.getPlayer().release();
        session.release();
        session = null;
        super.onDestroy();
    }
}
