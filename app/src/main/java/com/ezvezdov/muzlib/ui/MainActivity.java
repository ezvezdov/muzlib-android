package com.ezvezdov.muzlib.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadListener;
import com.ezvezdov.muzlib.core.DownloadSummary;
import com.ezvezdov.muzlib.core.Links;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.ezvezdov.muzlib.core.Stage;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Search and download screen in the style of the Android system apps: a search field
 * with filter chips, a list of results, and a card at the bottom that follows the
 * running download. Knows only the {@link MusicDownloader} port; the engine behind it
 * is chosen in {@link MuzlibApplication}.
 *
 * <p>Links work too: a link typed or pasted into the search field is looked up instead
 * of searched, and text shared from another app (the share sheet) is handled the same
 * way, with the download starting straight away.
 *
 * <p>Work runs on background threads owned by the activity; moving downloads to
 * WorkManager (so they survive the activity) is planned next.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";
    /** Shared text kept across the first-run setup screen. */
    static final String EXTRA_SHARED_TEXT = "shared_text";

    /** Searching stays possible while a download runs, so each has its own thread. */
    private final ExecutorService searchWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService downloadWorker = Executors.newSingleThreadExecutor();
    private ThumbnailLoader thumbnails;
    private Preferences preferences;
    private MusicDownloader downloader;

    private boolean engineReady;
    private boolean engineFailed;
    /** Incremented by every search; results of older searches are ignored. */
    private int searchOperation;
    private boolean hasSearched;
    /** True while the app itself sets the search field's text (not the user pasting). */
    private boolean settingQuery;
    private DownloadRun download;

    private TextInputEditText searchField;
    private ChipGroup filters;
    private LinearProgressIndicator searchBusy;
    private RecyclerView resultsView;
    private ResultsAdapter results;
    private View message;
    private ImageView messageIcon;
    private TextView messageTitle;
    private TextView messageBody;
    private MaterialCardView card;
    private ShapeableImageView cardCover;
    private ImageView cardStateIcon;
    private TextView cardTitle;
    private TextView cardSubtitle;
    private TextView cardCount;
    private LinearProgressIndicator cardProgress;
    private Button cardPlay;
    private Button cardAction;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = new Preferences(this);
        if (!((MuzlibApplication) getApplication()).libraryFolder().isChosen()) {
            // First launch: ask where music goes; the setup screen comes back here,
            // with the shared link if the app was opened from the share sheet
            Intent setup = new Intent(this, LibrarySetupActivity.class);
            String shared = sharedText(getIntent());
            if (shared != null) {
                setup.putExtra(EXTRA_SHARED_TEXT, shared);
            }
            startActivity(setup);
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        MuzlibApplication app = (MuzlibApplication) getApplication();
        downloader = app.downloader();
        thumbnails = new ThumbnailLoader();
        bindViews();
        applyInsets();

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_settings) {
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            }
            return false;
        });

        results = new ResultsAdapter(thumbnails, this::onDownloadClicked);
        resultsView.setLayoutManager(new LinearLayoutManager(this));
        resultsView.setAdapter(results);

        searchField.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                search();
                return true;
            }
            return false;
        });
        searchField.addTextChangedListener(new PasteWatcher());
        // Switching the filter repeats the search, like YouTube Music (a link has no filter)
        filters.setOnCheckedStateChangeListener((group, checked) -> {
            if (hasSearched && !Links.isLink(query())) {
                search();
            }
        });
        cardAction.setOnClickListener(v -> onCardAction());
        cardPlay.setOnClickListener(v -> openLastDownloaded());
        card.setOnClickListener(v -> showFailures());

        renderMessage();
        searchWorker.execute(() -> {
            try {
                downloader.prepare();
                ui(() -> {
                    engineReady = true;
                    renderMessage();
                });
            } catch (MuzlibException e) {
                Log.e(TAG, "Engine failed to start", e);
                ui(() -> {
                    engineFailed = true;
                    showMessage(R.drawable.ic_warning, getString(R.string.engine_failed), e.getMessage());
                });
            }
        });

        // Not after a rotation (already handled), nor when reopened from Recents with the old intent
        if (savedInstanceState == null
                && (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            handleSharedText(getIntent());
        }
    }

    /** Sharing again while the app is open (it runs as a single task) comes here. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (downloader != null) {
            handleSharedText(intent);
        }
    }

    /** The text another app shared with us (share sheet), or that the setup screen passed on. */
    private static String sharedText(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            return intent.getStringExtra(Intent.EXTRA_TEXT);
        }
        return intent.getStringExtra(EXTRA_SHARED_TEXT);
    }

    /**
     * A shared link is looked up and downloaded straight away (an artist asks first);
     * shared text without a link is searched for.
     */
    private void handleSharedText(Intent intent) {
        String text = sharedText(intent);
        if (text == null || text.isBlank() || engineFailed) {
            return;
        }
        Optional<String> link = Links.find(text);
        setQuery(link.orElse(text.trim()));
        if (link.isPresent()) {
            resolveLink(link.get(), true);
        } else {
            search();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (downloader == null) {
            return; // finished in onCreate to show the first-run setup
        }
        // Settings may have changed the cookies; the engine picks them up on its next call
        downloader.setCookies(preferences.cookieSource());
    }

    private void bindViews() {
        searchField = findViewById(R.id.search);
        filters = findViewById(R.id.filters);
        searchBusy = findViewById(R.id.search_busy);
        resultsView = findViewById(R.id.results);
        message = findViewById(R.id.message);
        messageIcon = findViewById(R.id.message_icon);
        messageTitle = findViewById(R.id.message_title);
        messageBody = findViewById(R.id.message_body);
        card = findViewById(R.id.download_card);
        cardCover = findViewById(R.id.download_cover);
        cardStateIcon = findViewById(R.id.download_state_icon);
        cardTitle = findViewById(R.id.download_title);
        cardSubtitle = findViewById(R.id.download_subtitle);
        cardCount = findViewById(R.id.download_count);
        cardProgress = findViewById(R.id.download_progress);
        cardPlay = findViewById(R.id.download_play);
        cardAction = findViewById(R.id.download_action);
    }

    /** Draws behind the system bars and keeps the list and the card clear of them and of the keyboard. */
    private void applyInsets() {
        View root = findViewById(R.id.main);
        int cardMargin = ((ViewGroup.MarginLayoutParams) card.getLayoutParams()).bottomMargin;
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, 0, bars.right, 0);
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
            params.bottomMargin = cardMargin + bars.bottom;
            card.setLayoutParams(params);
            updateListPadding(bars.bottom);
            return insets;
        });
        card.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
            int bottom = insets == null ? 0 : insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()).bottom;
            updateListPadding(bottom);
        });
    }

    private void updateListPadding(int systemBottom) {
        int cardSpace = card.getVisibility() == View.VISIBLE
                ? card.getHeight() + ((ViewGroup.MarginLayoutParams) card.getLayoutParams()).bottomMargin : systemBottom;
        int padding = Math.max(cardSpace, systemBottom);
        if (resultsView.getPaddingBottom() != padding) {
            // Called from a layout listener; changing padding inside the layout pass would relayout twice
            resultsView.post(() -> resultsView.setPadding(0, resultsView.getPaddingTop(), 0, padding));
        }
    }

    // ---- Search ----

    /** The filter chip's type, or null for "All". */
    private SearchType selectedType() {
        int checked = filters.getCheckedChipId();
        if (checked == R.id.filter_all) {
            return null;
        }
        if (checked == R.id.filter_albums) {
            return SearchType.ALBUM;
        }
        if (checked == R.id.filter_artists) {
            return SearchType.ARTIST;
        }
        if (checked == R.id.filter_songs) {
            return SearchType.SONG;
        }
        return null;
    }

    private String query() {
        return searchField.getText() == null ? "" : searchField.getText().toString().trim();
    }

    private void setQuery(String text) {
        settingQuery = true;
        searchField.setText(text);
        searchField.setSelection(text.length());
        settingQuery = false;
    }

    private void search() {
        String query = query();
        if (query.isEmpty() || engineFailed) {
            return;
        }
        if (Links.isLink(query)) {
            resolveLink(query, false);
            return;
        }
        hideKeyboard();
        if (download != null && download.running) {
            // The engine does one thing at a time (see ChaquopyMuzlibAdapter)
            Snackbar.make(card, R.string.search_after_download, Snackbar.LENGTH_LONG).setAnchorView(card).show();
        }
        SearchType type = selectedType();
        int op = ++searchOperation;
        hasSearched = true;
        searchBusy.setVisibility(View.VISIBLE);

        searchWorker.execute(() -> {
            try {
                // One free-text field: the whole query goes to muzlib as the search terms
                List<SearchResult> found = type == null ? downloader.searchAll(query)
                        : downloader.search(type, query, "");
                ui(() -> {
                    if (op == searchOperation) {
                        finishSearch();
                        results.submit(found);
                        resultsView.scrollToPosition(0);
                        if (found.isEmpty()) {
                            showMessage(R.drawable.ic_search, getString(R.string.no_results, query), null);
                        } else {
                            message.setVisibility(View.GONE);
                        }
                    }
                });
            } catch (MuzlibException e) {
                ui(() -> {
                    if (op == searchOperation) {
                        finishSearch();
                        results.submit(new ArrayList<>());
                        showMessage(R.drawable.ic_warning, getString(R.string.search_failed), e.getMessage());
                    }
                });
            }
        });
    }

    /**
     * Looks up a link and shows what it points to as the only result.
     *
     * @param download start downloading it right away (for links shared from other apps)
     */
    private void resolveLink(String link, boolean download) {
        if (engineFailed) {
            return;
        }
        hideKeyboard();
        int op = ++searchOperation;
        hasSearched = true;
        searchBusy.setVisibility(View.VISIBLE);

        searchWorker.execute(() -> {
            try {
                SearchResult found = downloader.resolveLink(link);
                ui(() -> {
                    if (op == searchOperation) {
                        finishSearch();
                        results.submit(List.of(found));
                        resultsView.scrollToPosition(0);
                        message.setVisibility(View.GONE);
                        if (download) {
                            onDownloadClicked(found);
                        }
                    }
                });
            } catch (MuzlibException e) {
                ui(() -> {
                    if (op == searchOperation) {
                        finishSearch();
                        results.submit(new ArrayList<>());
                        showLinkError(e);
                    }
                });
            }
        });
    }

    private void showLinkError(MuzlibException e) {
        switch (e.getKind()) {
            case UNSUPPORTED_LINK:
                showMessage(R.drawable.ic_link, getString(R.string.link_unsupported), getString(R.string.link_hint));
                break;
            case INVALID_LINK:
                showMessage(R.drawable.ic_link, getString(R.string.link_invalid), e.getMessage());
                break;
            default:
                showMessage(R.drawable.ic_warning, getString(R.string.search_failed), e.getMessage());
        }
    }

    /** Pasting a link into the search field looks it up at once, without pressing search. */
    private final class PasteWatcher implements TextWatcher {
        private boolean pastedLink;

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            // A paste inserts the whole link at once; typing adds a character or a word
            pastedLink = !settingQuery && count > 1 && count == s.length() && Links.isLink(s.toString());
        }

        @Override
        public void afterTextChanged(Editable s) {
            if (pastedLink) {
                pastedLink = false;
                searchField.post(MainActivity.this::search);
            }
        }
    }

    private void finishSearch() {
        searchBusy.setVisibility(View.INVISIBLE);
    }

    /** The empty state before the first search. */
    private void renderMessage() {
        if (hasSearched || engineFailed) {
            return;
        }
        showMessage(R.drawable.ic_music_note, getString(R.string.empty_title),
                engineReady ? getString(R.string.empty_body) : getString(R.string.starting));
    }

    private void showMessage(int icon, String title, String body) {
        message.setVisibility(View.VISIBLE);
        messageIcon.setImageResource(icon);
        messageTitle.setText(title);
        messageBody.setText(body);
        messageBody.setVisibility(body == null || body.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void hideKeyboard() {
        searchField.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        imm.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
    }

    // ---- Download ----

    private void onDownloadClicked(SearchResult result) {
        if (download != null && download.running) {
            Snackbar.make(card, R.string.busy_downloading, Snackbar.LENGTH_SHORT).setAnchorView(card).show();
            return;
        }
        if (result.type() == SearchType.ARTIST) {
            // A whole discography is a big download; ask first
            new MaterialAlertDialogBuilder(this)
                    .setIcon(R.drawable.ic_download)
                    .setTitle(getString(R.string.confirm_artist_title, result.name()))
                    .setMessage(R.string.confirm_artist_body)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.download, (d, w) -> startDownload(result))
                    .show();
        } else {
            startDownload(result);
        }
    }

    private void startDownload(SearchResult result) {
        DownloadRun run = new DownloadRun(result);
        download = run;
        results.setDownloading(result.id());

        cardTitle.setText(result.name());
        cardSubtitle.setText(R.string.retrieving);
        cardCount.setText("");
        cardProgress.setIndeterminate(true);
        cardProgress.setVisibility(View.VISIBLE);
        cardStateIcon.setVisibility(View.GONE);
        cardPlay.setVisibility(View.GONE);
        cardAction.setContentDescription(getString(R.string.cancel_download));
        cardCover.setImageDrawable(null);
        thumbnails.load(result.thumbnailUrl(), bitmap -> {
            if (download == run) {
                cardCover.setImageBitmap(bitmap);
            }
        });
        card.setVisibility(View.VISIBLE);

        downloadWorker.execute(() -> {
            try {
                DownloadSummary summary = downloader.download(result, preferences.audioFormat(), run);
                ui(() -> run.finished(summary, null));
            } catch (MuzlibException e) {
                ui(() -> run.finished(null, e.getMessage()));
            }
        });
    }

    /** The close button: stops a running download, or dismisses a finished one. */
    private void onCardAction() {
        if (download == null) {
            return;
        }
        if (download.running) {
            // muzlib can't interrupt a track halfway; it stops before the next one
            download.cancelRequested = true;
            cardSubtitle.setText(R.string.cancelling);
            cardAction.setEnabled(false);
        } else {
            download = null;
            card.setVisibility(View.GONE);
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(card);
            updateListPadding(insets == null ? 0 : insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()).bottom);
        }
    }

    /** One download: updates the card; callbacks arrive on the download thread. */
    private final class DownloadRun implements DownloadListener {
        final SearchResult result;
        volatile boolean cancelRequested;
        // Only touched on the main thread
        boolean running = true;
        int total;
        int completed;
        float trackFraction;
        volatile int lastTrackPercent = -1;
        /** A file path (app storage) or content URI (chosen folder). */
        String lastDownloaded;
        final List<String> failures = new ArrayList<>();

        DownloadRun(SearchResult result) {
            this.result = result;
        }

        private boolean current() {
            return download == this;
        }

        @Override
        public boolean isCancelled() {
            return cancelRequested;
        }

        @Override
        public void onTrackStarted(String title, int index, int total) {
            ui(() -> {
                this.total = total;
                trackFraction = 0;
                lastTrackPercent = -1;
                if (current() && !cancelRequested) {
                    cardSubtitle.setText(title);
                    showProgress();
                }
            });
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
            if (stage != Stage.DOWNLOADING || totalBytes <= 0) {
                return;
            }
            int percent = (int) Math.min(100, downloadedBytes * 100 / totalBytes);
            // yt-dlp reports many times a second; only redraw when the number changes
            if (percent != lastTrackPercent) {
                lastTrackPercent = percent;
                ui(() -> {
                    trackFraction = percent / 100f;
                    if (current()) {
                        showProgress();
                    }
                });
            }
        }

        @Override
        public void onTrackDownloaded(String title, String path) {
            ui(() -> {
                lastDownloaded = path;
                advance();
            });
        }

        @Override
        public void onTrackSkipped(String title) {
            ui(this::advance);
        }

        @Override
        public void onTrackFailed(String title, String reason) {
            Log.w(TAG, "Failed: " + title + ": " + reason);
            ui(() -> {
                failures.add(title + ": " + reason);
                advance();
            });
        }

        private void advance() {
            completed++;
            trackFraction = 0;
            if (current()) {
                showProgress();
            }
        }

        private void showProgress() {
            int shown = Math.max(total, completed);
            cardProgress.setIndeterminate(false);
            cardProgress.setProgressCompat(shown > 0 ? (int) ((completed + trackFraction) * 100 / shown) : 0, true);
            cardCount.setText(getString(R.string.track_count, Math.min(completed + 1, shown), shown));
        }

        void finished(DownloadSummary summary, String error) {
            running = false;
            if (summary != null && summary.failed() == 0 && !summary.cancelled()) {
                results.markDownloaded(result.id());
            }
            results.setDownloading(null);
            if (!current()) {
                return;
            }
            cardAction.setEnabled(true);
            cardAction.setContentDescription(getString(R.string.dismiss));
            cardProgress.setVisibility(View.GONE);
            cardCount.setText("");
            cardTitle.setText(result.name());
            cardPlay.setVisibility(lastDownloaded != null ? View.VISIBLE : View.GONE);

            int icon;
            if (error != null) {
                icon = R.drawable.ic_warning;
                cardSubtitle.setText(getString(R.string.download_failed) + ": " + error);
            } else if (summary.cancelled()) {
                icon = R.drawable.ic_close;
                cardSubtitle.setText(R.string.cancelled);
            } else if (summary.failed() > 0) {
                icon = R.drawable.ic_warning;
                cardSubtitle.setText(getString(R.string.done_with_failures, summary.failed()));
            } else {
                icon = R.drawable.ic_check;
                cardSubtitle.setText(R.string.done);
            }
            cardStateIcon.setImageResource(icon);
            cardStateIcon.setVisibility(View.VISIBLE);
        }
    }

    /** Tapping the card after a download with failures lists them. */
    private void showFailures() {
        if (download == null || download.running || download.failures.isEmpty()) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.failed_tracks)
                .setMessage(String.join("\n\n", download.failures))
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    /** Opens the last downloaded track in a music player. */
    private void openLastDownloaded() {
        if (download == null || download.lastDownloaded == null) {
            return;
        }
        String location = download.lastDownloaded;
        Uri uri = location.startsWith("content:") ? Uri.parse(location)
                : FileProvider.getUriForFile(this, getPackageName() + ".files", new File(location));
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "audio/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.open_music)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_player, Toast.LENGTH_SHORT).show();
        }
    }

    private void ui(Runnable action) {
        runOnUiThread(action);
    }

    @Override
    protected void onDestroy() {
        if (download != null) {
            download.cancelRequested = true;
        }
        searchWorker.shutdownNow();
        downloadWorker.shutdownNow();
        if (thumbnails != null) {
            thumbnails.shutdown();
        }
        super.onDestroy();
    }
}
