package com.ezvezdov.muzlib.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.storage.LibraryFolder;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.snackbar.Snackbar;

/**
 * Asks where downloaded music should go: on first launch (before the main screen) and
 * from Settings. Folders are granted through the system folder picker, which gives
 * access to that one folder only, so no storage permission is needed.
 */
public class LibrarySetupActivity extends AppCompatActivity {

    /** Opened from Settings rather than on first launch. */
    static final String EXTRA_FROM_SETTINGS = "from_settings";

    private enum Option { MUSIC, CUSTOM, APP }

    private LibraryFolder libraryFolder;
    private boolean fromSettings;
    private Option selected = Option.MUSIC;
    /** A folder picked through "Choose a folder", not yet confirmed with Continue. */
    private Uri customTree;

    private MaterialCardView musicCard;
    private MaterialCardView customCard;
    private MaterialCardView appCard;
    private TextView customPath;

    /** Continue with "Music folder": the picker opens at Music and the user confirms it. */
    private final ActivityResultLauncher<Uri> confirmMusicFolder =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), tree -> {
                if (tree != null) {
                    finishWith(tree);
                }
            });
    private final ActivityResultLauncher<Uri> chooseFolder =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), tree -> {
                if (tree != null) {
                    customTree = tree;
                    select(LibraryFolder.isMusicFolder(tree) ? Option.MUSIC : Option.CUSTOM);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_library_setup);
        libraryFolder = ((MuzlibApplication) getApplication()).libraryFolder();
        fromSettings = getIntent().getBooleanExtra(EXTRA_FROM_SETTINGS, false);

        View root = findViewById(R.id.setup_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        View back = findViewById(R.id.setup_back);
        back.setVisibility(fromSettings ? View.VISIBLE : View.GONE);
        back.setOnClickListener(v -> finish());

        musicCard = findViewById(R.id.option_music);
        customCard = findViewById(R.id.option_custom);
        appCard = findViewById(R.id.option_app);
        customPath = findViewById(R.id.option_custom_path);
        ((TextView) findViewById(R.id.option_music_path)).setText(R.string.setup_music_path);
        ((TextView) findViewById(R.id.option_app_path)).setText(
                ((MuzlibApplication) getApplication()).appStorageLibrary().getAbsolutePath());

        // Start from the current choice when changing it in Settings
        if (libraryFolder.isChosen()) {
            Uri tree = libraryFolder.tree();
            if (tree == null) {
                selected = Option.APP;
            } else if (!LibraryFolder.isMusicFolder(tree)) {
                selected = Option.CUSTOM;
                customTree = tree;
            }
        }

        musicCard.setOnClickListener(v -> select(Option.MUSIC));
        appCard.setOnClickListener(v -> select(Option.APP));
        customCard.setOnClickListener(v -> chooseFolder.launch(null));
        findViewById(R.id.setup_continue).setOnClickListener(v -> onContinue());
        render();
    }

    private void select(Option option) {
        selected = option;
        render();
    }

    /** Highlights the selected card, like a radio group. */
    private void render() {
        customPath.setText(customTree != null ? LibraryFolderNames.describe(customTree)
                : getString(R.string.setup_custom_summary));
        mark(musicCard, R.id.option_music_check, selected == Option.MUSIC);
        mark(customCard, R.id.option_custom_check, selected == Option.CUSTOM);
        mark(appCard, R.id.option_app_check, selected == Option.APP);
    }

    private void mark(MaterialCardView card, int checkId, boolean checked) {
        card.setStrokeColor(MaterialColors.getColor(card,
                checked ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOutlineVariant));
        card.setStrokeWidth(getResources().getDimensionPixelSize(checked ? R.dimen.card_stroke_checked : R.dimen.card_stroke));
        card.setCardBackgroundColor(MaterialColors.getColor(card, checked
                ? com.google.android.material.R.attr.colorSecondaryContainer
                : com.google.android.material.R.attr.colorSurfaceContainerLow));
        ((ImageView) findViewById(checkId)).setImageResource(checked ? R.drawable.ic_radio_checked : R.drawable.ic_radio_unchecked);
        card.setChecked(checked);
    }

    private void onContinue() {
        switch (selected) {
            case MUSIC -> {
                if (customTree != null && LibraryFolder.isMusicFolder(customTree)) {
                    finishWith(customTree);
                } else {
                    confirmMusicFolder.launch(LibraryFolder.musicFolderHint());
                }
            }
            case CUSTOM -> {
                if (customTree != null) {
                    finishWith(customTree);
                } else {
                    chooseFolder.launch(null);
                }
            }
            case APP -> {
                libraryFolder.useAppStorage();
                done();
            }
        }
    }

    private void finishWith(Uri tree) {
        try {
            libraryFolder.useFolder(tree);
        } catch (SecurityException e) {
            Snackbar.make(findViewById(R.id.setup_root), R.string.setup_no_access, Snackbar.LENGTH_LONG).show();
            return;
        }
        done();
    }

    private void done() {
        if (!fromSettings) {
            // Pass on a link shared before the library was set up
            Intent main = new Intent(this, MainActivity.class);
            Intent shared = getIntent();
            if (shared.getStringExtra(MainActivity.EXTRA_SHARED_TEXT) != null) {
                main.setAction(MainActivity.ACTION_SHARED_TEXT).setData(shared.getData())
                        .putExtra(MainActivity.EXTRA_SHARED_TEXT, shared.getStringExtra(MainActivity.EXTRA_SHARED_TEXT));
            }
            startActivity(main);
        }
        finish();
    }
}
