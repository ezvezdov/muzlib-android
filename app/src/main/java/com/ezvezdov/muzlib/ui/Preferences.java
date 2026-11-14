package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.SharedPreferences;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.AudioFormat;

/** User settings that outlive the app, stored in SharedPreferences. */
final class Preferences {

    private static final String FILE = "settings";
    private static final String AUDIO_FORMAT = "audio_format";

    private final SharedPreferences prefs;

    Preferences(Context context) {
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    AudioFormat audioFormat() {
        try {
            return AudioFormat.valueOf(prefs.getString(AUDIO_FORMAT, AudioFormat.M4A.name()));
        } catch (IllegalArgumentException e) {
            return AudioFormat.M4A;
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
}
