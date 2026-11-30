package com.ezvezdov.muzlib.ui;

import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;

import java.util.Locale;

/**
 * Streaming in the song window: its round Play button plays the song ({@link Playback}) and
 * then pauses and resumes it, with a ring around it while the stream loads; while this song
 * is the one playing, a slider under the buttons shows where it is and seeks. Closing the
 * window stops the music.
 */
final class SongPlayer implements Playback.Listener {

    private static final long TICK_MS = 500;

    private final SearchResult song;
    private final Playback playback;
    private final MaterialButton play;
    private final View busy;
    private final View progress;
    private final Slider slider;
    private final TextView elapsed;
    private final TextView total;
    private final View error;
    private final Runnable tick = this::tick;
    private boolean dragging;

    SongPlayer(View sheet, SearchResult song) {
        this.song = song;
        playback = Playback.get(sheet.getContext());
        play = sheet.findViewById(R.id.song_play);
        busy = sheet.findViewById(R.id.song_play_busy);
        progress = sheet.findViewById(R.id.song_progress);
        slider = sheet.findViewById(R.id.song_slider);
        elapsed = sheet.findViewById(R.id.song_elapsed);
        total = sheet.findViewById(R.id.song_total);
        error = sheet.findViewById(R.id.song_play_error);
        play.setOnClickListener(v -> {
            if (isThisSong()) {
                playback.toggle();
            } else {
                playback.play(song);
            }
        });
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider s) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(@NonNull Slider s) {
                dragging = false;
                playback.seekTo((long) (s.getValue() * playback.durationMs()));
            }
        });
        slider.addOnChangeListener((s, value, fromUser) -> {
            if (fromUser) {
                elapsed.setText(time((long) (value * playback.durationMs())));
            }
        });
        // Listens only while the window is open
        play.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View v) {
                playback.addListener(SongPlayer.this);
                onPlaybackChanged();
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View v) {
                playback.removeListener(SongPlayer.this);
                play.removeCallbacks(tick);
                // Closing the window stops the music
                if (isThisSong()) {
                    playback.stop();
                }
            }
        });
    }

    /** Finds the song's stream ahead, so Play starts at once. */
    void prefetch() {
        if (!song.link().isEmpty() && !isThisSong()) {
            playback.prefetch(song);
        }
    }

    private boolean isThisSong() {
        return playback.song() != null && playback.song().id().equals(song.id());
    }

    @Override
    public void onPlaybackChanged() {
        boolean mine = isThisSong();
        boolean loading = mine && playback.loading();
        boolean playing = mine && playback.playing();
        busy.setVisibility(loading ? View.VISIBLE : View.GONE);
        play.setIconResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(play.getContext().getString(playing ? R.string.pause : R.string.play));
        error.setVisibility(mine && playback.error() != null ? View.VISIBLE : View.GONE);
        progress.setVisibility(mine && playback.error() == null ? View.VISIBLE : View.GONE);
        tick();
    }

    /** Moves the slider along while playing. */
    private void tick() {
        play.removeCallbacks(tick);
        if (!isThisSong()) {
            return;
        }
        long duration = playback.durationMs();
        long position = Math.min(playback.positionMs(), Math.max(duration, 0));
        if (!dragging) {
            slider.setEnabled(duration > 0);
            slider.setValue(duration > 0 ? Math.min(1f, (float) position / duration) : 0f);
            elapsed.setText(time(position));
        }
        total.setText(duration > 0 ? time(duration) : "");
        if (playback.playing()) {
            play.postDelayed(tick, TICK_MS);
        }
    }

    /** "3:07" */
    private static String time(long ms) {
        long seconds = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
}
