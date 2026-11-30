package com.ezvezdov.muzlib.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.Links;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Search and download screen in the style of the Android system apps: a search field
 * with filter chips, a list of results, and a bar at the bottom that follows the
 * running download. Knows only the {@link MusicDownloader} port; the engine behind it
 * is chosen in {@link MuzlibApplication}.
 *
 * <p>Links work too: a link typed or pasted into the search field is looked up instead
 * of searched, and text shared from another app (the share sheet) is handled the same
 * way, opening what the link points to (a song's details, an album's or artist's page).
 *
 * <p>Tapping a result opens it (a song's details, an album's or artist's page); its
 * download button adds it to the app's download queue, shown at the bottom
 * ({@link QueueSheet}).
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";
    /** Log tag for timings measured in the evaluation (docs/evaluation-week4.md). */
    private static final String TIMING = "MuzlibTiming";
    /** Text shared from another app, passed on by {@link ShareActivity} or the setup screen. */
    static final String EXTRA_SHARED_TEXT = "shared_text";
    static final String ACTION_SHARED_TEXT = "com.ezvezdov.muzlib.action.SHARED_TEXT";

    /** Searching stays possible while a download runs, so each has its own thread. */
    private final ExecutorService searchWorker = Executors.newSingleThreadExecutor();
    private ThumbnailLoader thumbnails;
    private Preferences preferences;
    /** Search at the bottom (Settings), as when the screen was made; see {@link BottomBar}. */
    private boolean bottomControls;
    private BottomBar bottomBar;
    private MusicDownloader downloader;
    private QueueSheet queueSheet;

    private boolean engineReady;
    private boolean engineFailed;
    /** Incremented by every search; results of older searches are ignored. */
    private int searchOperation;
    private boolean hasSearched;
    /** The share last handled (its data URI), so a restored screen doesn't repeat it. */
    private String handledShare;
    private static final String STATE_HANDLED_SHARE = "handled_share";
    /** True while the app itself sets the search field's text (not the user pasting). */
    private boolean settingQuery;

    private TextInputEditText searchField;
    private ChipGroup filters;
    private LinearProgressIndicator searchBusy;
    private RecyclerView resultsView;
    private ResultsAdapter results;
    private View message;
    private ImageView messageIcon;
    private TextView messageTitle;
    private TextView messageBody;
    private Button messageCopy;
    private View root;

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
                setup.setData(getIntent().getData()).putExtra(EXTRA_SHARED_TEXT, shared);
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

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_settings) {
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            }
            if (item.getItemId() == R.id.action_open_folder) {
                openMusicFolder();
                return true;
            }
            return false;
        });

        results = new ResultsAdapter(thumbnails, result -> queueSheet.add(result), this::onResultOpened);
        // With controls at the bottom the best results are nearest the search field: bottom-up
        bottomControls = preferences.bottomControls();
        resultsView.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, bottomControls));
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
        // Back leaves the app without closing this screen, so the search and its results are
        // still there when coming back (Android only does this by itself when the screen was
        // opened from the launcher, not e.g. after the first-run setup or a share)
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                moveTaskToBack(true);
            }
        });
        queueSheet = new QueueSheet(this, root, thumbnails);
        queueSheet.setOnQueueChanged(results::setQueue);
        queueSheet.setOnBottomSpaceChanged(this::updateListPadding);
        // The bottom bar: the search, with controls at the bottom (it hides while empty)
        bottomBar = new BottomBar(this, queueSheet);
        bottomBar.setOnHeightChanged(this::updateListPadding);
        if (bottomControls) {
            View searchBox = (View) findViewById(R.id.search_layout).getParent();
            searchBox.setPadding(searchBox.getPaddingLeft(), 0, searchBox.getPaddingRight(), searchBox.getPaddingBottom());
            bottomBar.add(searchBusy, searchBox);
            // No big "Muzlib" title: a small one in the top bar, as when the big one has
            // collapsed in the usual layout, with the folder and settings buttons. Nothing collapses:
            // that would push the list's bottom (the best results, bottom-up) below the screen
            CollapsingToolbarLayout title = (CollapsingToolbarLayout) toolbar.getParent();
            title.setTitleEnabled(false);
            toolbar.setTitle(R.string.app_name);
            AppBarLayout.LayoutParams params = (AppBarLayout.LayoutParams) title.getLayoutParams();
            params.setScrollFlags(0);
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            title.setLayoutParams(params);
            
        }
        applyInsets();

        renderMessage();
        long engineStart = SystemClock.elapsedRealtime();
        searchWorker.execute(() -> {
            try {
                downloader.prepare();
                // For the evaluation: how long the embedded Python engine takes to start
                Log.i(TIMING, "engine ready in " + (SystemClock.elapsedRealtime() - engineStart) + " ms");
                ui(() -> {
                    engineReady = true;
                    renderMessage();
                });
            } catch (MuzlibException e) {
                Log.e(TAG, "Engine failed to start", e);
                ui(() -> {
                    engineFailed = true;
                    showError(R.drawable.ic_warning, getString(R.string.engine_failed), e.getMessage());
                });
            }
        });

        if (savedInstanceState != null) {
            handledShare = savedInstanceState.getString(STATE_HANDLED_SHARE);
        }
        // Not when reopened from Recents with an old intent
        if ((getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            handleSharedText(getIntent());
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_HANDLED_SHARE, handledShare);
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

    /** The text another app shared with us, as passed on by {@link ShareActivity} or the setup screen. */
    private static String sharedText(Intent intent) {
        return intent.getStringExtra(EXTRA_SHARED_TEXT);
    }

    /**
     * A shared link opens what it points to: a song's details, an album's or artist's
     * page, where it can be downloaded. Shared text without a link is searched for.
     */
    private void handleSharedText(Intent intent) {
        String text = sharedText(intent);
        // Every share has its own data URI; a restored screen (rotation, the process
        // stopped in the background) must not handle the same share twice
        String share = intent.getDataString() != null ? intent.getDataString() : text;
        if (text == null || text.isBlank() || engineFailed || share.equals(handledShare)) {
            return;
        }
        handledShare = share;
        Optional<String> link = Links.find(text);
        setQuery(link.orElse(text.trim()));
        if (link.isPresent()) {
            resolveLink(link.get(), true);  // shared: open it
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
        if (bottomControls != preferences.bottomControls()) {
            recreate(); // the controls moved (Settings)
        }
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
        messageCopy = findViewById(R.id.message_copy);
        root = findViewById(R.id.main);
    }

    /** Draws behind the system bars and keeps the list and the queue clear of them and of the keyboard. */
    private void applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            queueSheet.applyInsets(bars);
            updateListPadding();
            return insets;
        });
    }

    /** Keeps the last results clear of the collapsed queue bar, the navigation bar and the keyboard. */
    private void updateListPadding() {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        int system = insets == null ? 0 : insets.getInsets(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()).bottom;
        int padding = Math.max(queueSheet.bottomSpace(), system);
        if (bottomBar != null) { // made after the queue, which may call this first
            bottomBar.place();
            padding = bottomBar.coveredHeight();
        }
        int bottom = padding;
        if (resultsView.getPaddingBottom() != bottom) {
            // Called from layout listeners; changing padding inside the layout pass would relayout twice
            resultsView.post(() -> {
                // Bottom-up, the best result stays in view above the bar when the space changes
                LinearLayoutManager layout = (LinearLayoutManager) resultsView.getLayoutManager();
                boolean atStart = bottomControls && layout != null && layout.findFirstVisibleItemPosition() <= 0;
                resultsView.setPadding(0, resultsView.getPaddingTop(), 0, bottom);
                if (atStart) {
                    resultsView.scrollToPosition(0);
                }
            });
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
        SearchType type = selectedType();
        int op = ++searchOperation;
        hasSearched = true;
        searchBusy.setVisibility(View.VISIBLE);
        long searchStart = SystemClock.elapsedRealtime();

        searchWorker.execute(() -> {
            try {
                // One free-text field: the whole query goes to muzlib as the search terms
                List<SearchResult> found = type == null ? downloader.searchAll(query)
                        : downloader.search(type, query, "");
                // For the evaluation: search time, and whether a download was running meanwhile
                Log.i(TIMING, "search took " + (SystemClock.elapsedRealtime() - searchStart) + " ms, "
                        + found.size() + " results, downloading=" + ((MuzlibApplication) getApplication()).downloadQueue().hasWork());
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
                        showError(R.drawable.ic_warning, getString(R.string.search_failed), e.getMessage());
                    }
                });
            }
        });
    }

    /**
     * Looks up a link and shows what it points to as the only result.
     *
     * @param open also open it, as if its row were tapped (for links shared from other apps)
     */
    private void resolveLink(String link, boolean open) {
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
                        if (open) {
                            onResultOpened(found);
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
                showError(R.drawable.ic_link, getString(R.string.link_invalid), e.getMessage());
                break;
            default:
                showError(R.drawable.ic_warning, getString(R.string.search_failed), e.getMessage());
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
        messageCopy.setVisibility(View.GONE);
    }

    /** Like {@link #showMessage}, with a button that copies the error for a bug report. */
    private void showError(int icon, String title, String details) {
        showMessage(icon, title, details);
        messageCopy.setVisibility(View.VISIBLE);
        messageCopy.setOnClickListener(v -> ErrorClipboard.copy(this, title, details));
    }

    private void hideKeyboard() {
        searchField.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        imm.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
    }

    // ---- Opening and downloading results ----

    /** Tapping a row opens it: a song's details, or an album's or artist's page. */
    private void onResultOpened(SearchResult result) {
        if (result.type() == SearchType.SONG) {
            SongSheet.show(this, result, thumbnails, queueSheet::add);
        } else {
            BrowseActivity.open(this, result);
        }
    }

    /** Shows the music folder in the Files app (or whichever file manager handles folders). */
    private void openMusicFolder() {
        Uri tree = ((MuzlibApplication) getApplication()).libraryFolder().tree();
        if (tree == null) {
            // App storage (Android/data) is closed to file managers since Android 11
            queueSheet.snackbar(Snackbar.make(root, R.string.folder_in_app_storage, Snackbar.LENGTH_LONG)
                    .setAction(R.string.choose_folder, v -> startActivity(new Intent(this, LibrarySetupActivity.class)
                            .putExtra(LibrarySetupActivity.EXTRA_FROM_SETTINGS, true))));
            return;
        }
        Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            queueSheet.snackbar(Snackbar.make(root, R.string.no_file_manager, Snackbar.LENGTH_LONG));
        }
    }

    private void ui(Runnable action) {
        runOnUiThread(action);
    }

    @Override
    protected void onDestroy() {
        // Downloads go on: the queue belongs to the app, not to this screen
        if (queueSheet != null) {
            queueSheet.destroy();
        }
        searchWorker.shutdownNow();
        if (thumbnails != null) {
            thumbnails.shutdown();
        }
        super.onDestroy();
    }
}
