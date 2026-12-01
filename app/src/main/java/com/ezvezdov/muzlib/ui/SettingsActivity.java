package com.ezvezdov.muzlib.ui;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.AudioFormat;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Library and account settings, laid out like the system Settings app. */
public class SettingsActivity extends AppCompatActivity {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private Preferences preferences;
    private CookieStore cookieStore;
    private TextView audioFormatSummary;
    private TextView cookiesSummary;

    private final ActivityResultLauncher<String[]> importCookies =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onCookieFilePicked);
    private final ActivityResultLauncher<Intent> signIn =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK) {
                    showCookies();
                    snackbar(getString(R.string.cookies_signed_in));
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_settings);
        preferences = new Preferences(this);
        cookieStore = new CookieStore(this);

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
        MaterialSwitch bottomControls = findViewById(R.id.bottom_controls_switch);
        bottomControls.setChecked(preferences.bottomControls());
        findViewById(R.id.row_bottom_controls).setOnClickListener(v -> {
            bottomControls.toggle();
            preferences.setBottomControls(bottomControls.isChecked());
        });

        cookiesSummary = findViewById(R.id.cookies_summary);
        showCookies();
        findViewById(R.id.row_cookies).setOnClickListener(v -> chooseCookies());
        findViewById(R.id.row_sign_in).setOnClickListener(v ->
                signIn.launch(new Intent(this, SignInActivity.class)));
        // Cookie files are plain text, but file managers label them inconsistently
        findViewById(R.id.row_import).setOnClickListener(v -> importCookies.launch(new String[]{"*/*"}));
        findViewById(R.id.row_remove).setOnClickListener(v -> confirmRemoveCookies());

        findViewById(R.id.row_library).setOnClickListener(v -> startActivity(
                new Intent(this, LibrarySetupActivity.class).putExtra(LibrarySetupActivity.EXTRA_FROM_SETTINGS, true)));
        ((TextView) findViewById(R.id.version_summary)).setText(versionName());
    }

    private void showAudioFormat() {
        AudioFormat format = preferences.audioFormat();
        audioFormatSummary.setText(getString(R.string.setting_summary,
                getString(Preferences.label(format)), getString(Preferences.summary(format))));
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

    @Override
    protected void onResume() {
        super.onResume();
        // Back from the folder chooser
        ((TextView) findViewById(R.id.library_folder_summary)).setText(
                ((MuzlibApplication) getApplication()).libraryFolder().describe());
    }

    // ---- Cookies ----

    private void showCookies() {
        int summary = switch (preferences.cookieMode()) {
            case NONE -> R.string.cookies_none_summary;
            case INCLUDED -> R.string.cookies_included_summary;
            case YOURS -> !cookieStore.exists() ? R.string.cookies_yours_missing
                    : cookieStore.isSignedIn() ? R.string.cookies_yours_signed_in : R.string.cookies_yours_anonymous;
        };
        int title = switch (preferences.cookieMode()) {
            case NONE -> R.string.cookies_none;
            case INCLUDED -> R.string.cookies_included;
            case YOURS -> R.string.cookies_yours;
        };
        cookiesSummary.setText(getString(R.string.setting_summary, getString(title), getString(summary)));
        boolean hasOwn = cookieStore.exists();
        findViewById(R.id.row_remove).setVisibility(hasOwn ? View.VISIBLE : View.GONE);
        findViewById(R.id.remove_divider).setVisibility(hasOwn ? View.VISIBLE : View.GONE);
    }

    private void chooseCookies() {
        Preferences.CookieMode[] modes = Preferences.CookieMode.values();
        String[] labels = {getString(R.string.cookies_none), getString(R.string.cookies_included),
                getString(R.string.cookies_yours)};
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cookies)
                .setSingleChoiceItems(labels, preferences.cookieMode().ordinal(), (dialog, which) -> {
                    dialog.dismiss();
                    if (modes[which] == Preferences.CookieMode.YOURS && !cookieStore.exists()) {
                        snackbar(getString(R.string.cookies_yours_missing));
                        return;
                    }
                    preferences.setCookieMode(modes[which]);
                    showCookies();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Reads, checks and saves a picked cookies file off the main thread. */
    private void onCookieFilePicked(Uri uri) {
        if (uri == null) {
            return;
        }
        io.execute(() -> {
            String message;
            try {
                cookieStore.save(readSmallFile(uri));
                preferences.setCookieMode(Preferences.CookieMode.YOURS);
                message = getString(R.string.cookies_imported);
            } catch (IllegalArgumentException e) {
                message = getString(R.string.cookies_invalid);
            } catch (FileTooBigException e) {
                message = getString(R.string.cookies_too_big);
            } catch (IOException e) {
                message = getString(R.string.cookies_save_failed, e.getMessage());
            }
            String shown = message;
            runOnUiThread(() -> {
                showCookies();
                snackbar(shown);
            });
        });
    }

    private static final class FileTooBigException extends IOException {
    }

    private String readSmallFile(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Can't open the file");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > CookieStore.MAX_SIZE) {
                    throw new FileTooBigException();
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void confirmRemoveCookies() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.remove_cookies_confirm)
                .setMessage(R.string.remove_cookies_summary)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.remove, (d, w) -> {
                    cookieStore.delete();
                    // Also sign the embedded browser out, so the next sign-in starts fresh
                    CookieManager.getInstance().removeAllCookies(null);
                    CookieManager.getInstance().flush();
                    if (preferences.cookieMode() == Preferences.CookieMode.YOURS) {
                        preferences.setCookieMode(Preferences.CookieMode.NONE);
                    }
                    showCookies();
                    snackbar(getString(R.string.cookies_removed));
                })
                .show();
    }

    private void snackbar(String text) {
        Snackbar.make(findViewById(R.id.settings_root), text, Snackbar.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        io.shutdown();
        super.onDestroy();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }
}
