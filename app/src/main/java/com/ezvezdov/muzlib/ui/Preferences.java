package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.AudioFormat;
import com.ezvezdov.muzlib.core.CookieSource;
import com.ezvezdov.muzlib.core.ReleaseSort;

/** User settings that outlive the app, stored in SharedPreferences. */
public final class Preferences {

    private static final String FILE = "settings";
    private static final String AUDIO_FORMAT = "audio_format";
    private static final String COOKIE_MODE = "cookie_mode";
    private static final String RELEASE_SORT = "release_sort";
    private static final String BOTTOM_CONTROLS = "bottom_controls";
    private static final String ASKED_NOTIFICATIONS = "asked_notifications";
    /** Opus: YouTube's own format, so no conversion and the smallest files. */
    private static final AudioFormat DEFAULT_FORMAT = AudioFormat.OPUS;

    /** The cookie choices in Settings. */
    enum CookieMode { NONE, INCLUDED, YOURS }

    private final Context context;
    private final SharedPreferences prefs;

    public Preferences(Context context) {
        this.context = context.getApplicationContext();
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    CookieMode cookieMode() {
        try {
            return CookieMode.valueOf(prefs.getString(COOKIE_MODE, CookieMode.NONE.name()));
        } catch (IllegalArgumentException e) {
            return CookieMode.NONE;
        }
    }

    void setCookieMode(CookieMode mode) {
        prefs.edit().putString(COOKIE_MODE, mode.name()).apply();
    }

    /** What to hand the engine; falls back to no cookies if the user's file is gone. */
    public CookieSource cookieSource() {
        CookieStore store = new CookieStore(context);
        return switch (cookieMode()) {
            case NONE -> CookieSource.NONE;
            case INCLUDED -> CookieSource.INCLUDED;
            case YOURS -> store.exists() ? new CookieSource.FromFile(store.file()) : CookieSource.NONE;
        };
    }

    /** "Controls at the bottom": the search field and filters in a bar at the bottom (see {@link BottomBar}). */
    boolean bottomControls() {
        return prefs.getBoolean(BOTTOM_CONTROLS, false);
    }

    void setBottomControls(boolean bottom) {
        prefs.edit().putBoolean(BOTTOM_CONTROLS, bottom).apply();
    }

    /** Whether the app has asked to show notifications (asked once, with the first download). */
    boolean askedNotifications() {
        return prefs.getBoolean(ASKED_NOTIFICATIONS, false);
    }

    void setAskedNotifications() {
        prefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply();
    }

    AudioFormat audioFormat() {
        try {
            return AudioFormat.valueOf(prefs.getString(AUDIO_FORMAT, DEFAULT_FORMAT.name()));
        } catch (IllegalArgumentException e) {
            return DEFAULT_FORMAT;
        }
    }

    void setAudioFormat(AudioFormat format) {
        prefs.edit().putString(AUDIO_FORMAT, format.name()).apply();
    }

    static int label(AudioFormat format) {
        return switch (format) {
            case M4A -> R.string.format_m4a;
            case OPUS -> R.string.format_opus;
            case MP3 -> R.string.format_mp3;
        };
    }

    static int summary(AudioFormat format) {
        return switch (format) {
            case M4A -> R.string.format_m4a_summary;
            case OPUS -> R.string.format_opus_summary;
            case MP3 -> R.string.format_mp3_summary;
        };
    }

    /** How artist pages sort albums, singles and songs; newest first until changed. */
    ReleaseSort releaseSort() {
        try {
            return ReleaseSort.valueOf(prefs.getString(RELEASE_SORT, ReleaseSort.NEWEST.name()));
        } catch (IllegalArgumentException e) {
            return ReleaseSort.NEWEST;
        }
    }

    void setReleaseSort(ReleaseSort sort) {
        prefs.edit().putString(RELEASE_SORT, sort.name()).apply();
    }
}
