package com.ezvezdov.muzlib.ui;

import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.AudioFormat;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Library settings, laid out like the system Settings app. */
public class SettingsActivity extends AppCompatActivity {

    private Preferences preferences;
    private TextView audioFormatSummary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);
        preferences = new Preferences(this);

        MaterialToolbar toolbar = findViewById(R.id.settings_toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.settings_scroll), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, bars.bottom);
            return insets;
        });

        audioFormatSummary = findViewById(R.id.audio_format_summary);
        showAudioFormat();
        findViewById(R.id.row_audio_format).setOnClickListener(v -> chooseAudioFormat());

        MuzlibApplication app = (MuzlibApplication) getApplication();
        ((TextView) findViewById(R.id.library_folder_summary)).setText(app.libraryDir().getAbsolutePath());
        ((TextView) findViewById(R.id.version_summary)).setText(versionName());
    }

    private void showAudioFormat() {
        AudioFormat format = preferences.audioFormat();
        audioFormatSummary.setText(getString(Preferences.label(format)) + " · "
                + getString(Preferences.summary(format)));
    }

    /** Single-choice dialog, as the system apps use for picking one option. */
    private void chooseAudioFormat() {
        AudioFormat[] formats = AudioFormat.values();
        String[] labels = new String[formats.length];
        for (int i = 0; i < formats.length; i++) {
            labels[i] = getString(Preferences.label(formats[i]));
        }
        int checked = preferences.audioFormat().ordinal();
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.audio_format)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    preferences.setAudioFormat(formats[which]);
                    showAudioFormat();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }
}
