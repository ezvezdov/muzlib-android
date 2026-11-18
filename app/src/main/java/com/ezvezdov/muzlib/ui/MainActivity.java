package com.ezvezdov.muzlib.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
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
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.Links;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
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
 * with filter chips, a list of results, and a bar at the bottom that follows the
 * running download. Knows only the {@link MusicDownloader} port; the engine behind it
 * is chosen in {@link MuzlibApplication}.
 *
 * <p>Links work too: a link typed or pasted into the search field is looked up instead
 * of searched, and text shared from another app (the share sheet) is handled the same
 * way, with the download starting straight away.
 *
 * <p>Downloads go into the app's {@link DownloadQueue}, shown in a bottom sheet: collapsed
 * it's a bar with the current download, tapped or dragged up it lists the whole queue.
 * The queue outlives this screen; a foreground service (so Android doesn't stop downloads
 * while the app is in the background) is planned next.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";
    /** Text shared from another app, passed on by {@link ShareActivity} or the setup screen. */
    static final String EXTRA_SHARED_TEXT = "shared_text";
    static final String ACTION_SHARED_TEXT = "com.ezvezdov.muzlib.action.SHARED_TEXT";

    /** Searching stays possible while a download runs, so each has its own thread. */
    private final ExecutorService searchWorker = Executors.newSingleThreadExecutor();
    private ThumbnailLoader thumbnails;
    private Preferences preferences;
    private MusicDownloader downloader;
    private DownloadQueue queue;
    private final DownloadQueue.Listener queueListener = this::onQueueChanged;
    private List<DownloadQueue.Item> queueItems = List.of();
    /** The download the collapsed bar shows, or null. */
    private DownloadQueue.Item focused;
    private int navigationInset;
    private int statusInset;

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
    private View queueSheet;
    private BottomSheetBehavior<View> sheet;
    private View queueHeader;
    private View queueTitleRow;
    private RecyclerView queueList;
    private QueueAdapter queueAdapter;
    private Button queueClear;
    private ShapeableImageView cardCover;
    private ImageView cardStateIcon;
    private TextView cardTitle;
    private TextView cardSubtitle;
    private TextView cardCount;
    private LinearProgressIndicator cardProgress;
    private TextView cardPercent;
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
        queue = app.downloadQueue();
        thumbnails = new ThumbnailLoader();
        bindViews();
        applyInsets();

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
        setUpQueue();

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
     * A shared link is looked up and downloaded straight away (an artist asks first);
     * shared text without a link is searched for.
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
        messageCopy = findViewById(R.id.message_copy);
        root = findViewById(R.id.main);
        queueSheet = findViewById(R.id.queue_sheet);
        queueHeader = findViewById(R.id.queue_header);
        queueTitleRow = findViewById(R.id.queue_title_row);
        queueList = findViewById(R.id.queue_list);
        queueClear = findViewById(R.id.queue_clear);
        cardCover = findViewById(R.id.download_cover);
        cardStateIcon = findViewById(R.id.download_state_icon);
        cardTitle = findViewById(R.id.download_title);
        cardSubtitle = findViewById(R.id.download_subtitle);
        cardCount = findViewById(R.id.download_count);
        cardProgress = findViewById(R.id.download_progress);
        cardPercent = findViewById(R.id.download_percent);
        cardPlay = findViewById(R.id.download_play);
        cardAction = findViewById(R.id.download_action);
    }

    /** Draws behind the system bars and keeps the list and the queue clear of them and of the keyboard. */
    private void applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            navigationInset = bars.bottom;
            statusInset = bars.top;
            queueList.setPadding(0, 0, 0, bars.bottom);
            fitQueueSheet();
            updatePeek();
            return insets;
        });
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitQueueSheet());
    }

    /**
     * Opened, the queue reaches up to the status bar. Done with the sheet's height: the
     * bottom sheet behaviour ignores a top margin.
     */
    private void fitQueueSheet() {
        int height = root.getHeight() - statusInset;
        ViewGroup.LayoutParams params = queueSheet.getLayoutParams();
        if (root.getHeight() > 0 && params.height != height) {
            params.height = height;
            // May be called during layout
            queueSheet.post(() -> queueSheet.setLayoutParams(params));
        }
    }

    /** Keeps the last results clear of the collapsed queue bar, the navigation bar and the keyboard. */
    private void updateListPadding() {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        int system = insets == null ? 0 : insets.getInsets(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()).bottom;
        int queueSpace = sheet == null || sheet.getState() == BottomSheetBehavior.STATE_HIDDEN ? 0 : sheet.getPeekHeight();
        int padding = Math.max(queueSpace, system);
        if (resultsView.getPaddingBottom() != padding) {
            // Called from layout listeners; changing padding inside the layout pass would relayout twice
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
        if (downloading()) {
            // The engine does one thing at a time (see ChaquopyMuzlibAdapter)
            snackbar(Snackbar.make(root, R.string.search_after_download, Snackbar.LENGTH_LONG));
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
                        showError(R.drawable.ic_warning, getString(R.string.search_failed), e.getMessage());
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

    // ---- Download queue ----

    private void onDownloadClicked(SearchResult result) {
        if (result.type() == SearchType.ARTIST) {
            // A whole discography is a big download; ask first
            new MaterialAlertDialogBuilder(this)
                    .setIcon(R.drawable.ic_download)
                    .setTitle(getString(R.string.confirm_artist_title, result.name()))
                    .setMessage(R.string.confirm_artist_body)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.download, (d, w) -> enqueue(result))
                    .show();
        } else {
            enqueue(result);
        }
    }

    private void enqueue(SearchResult result) {
        boolean busy = downloading();
        queue.add(result, preferences.audioFormat());
        if (busy) {
            snackbar(Snackbar.make(root, R.string.queue_added, Snackbar.LENGTH_LONG)
                    .setAction(R.string.queue_show, v -> sheet.setState(BottomSheetBehavior.STATE_EXPANDED)));
        }
    }

    private boolean downloading() {
        for (DownloadQueue.Item item : queueItems) {
            if (!item.state().finished()) {
                return true;
            }
        }
        return false;
    }

    /** Shows a snackbar above the collapsed queue bar, so it doesn't cover it. */
    private void snackbar(Snackbar snackbar) {
        if (sheet.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
            snackbar.setAnchorView(queueSheet);
        }
        snackbar.show();
    }

    private void setUpQueue() {
        queueAdapter = new QueueAdapter(thumbnails, new QueueAdapter.Actions() {
            @Override
            public void remove(DownloadQueue.Item item) {
                queue.remove(item.id());
            }

            @Override
            public void showProblem(DownloadQueue.Item item) {
                MainActivity.this.showProblem(item);
            }

            @Override
            public void play(DownloadQueue.Item item) {
                openTrack(item.lastDownloaded());
            }
        });
        queueList.setLayoutManager(new LinearLayoutManager(this));
        queueList.setAdapter(queueAdapter);
        // Progress redraws rows many times a second; the change animation would make them blink
        queueList.setItemAnimator(null);

        sheet = BottomSheetBehavior.from(queueSheet);
        sheet.setState(BottomSheetBehavior.STATE_HIDDEN);
        // Back leaves the app without closing this screen, so the search and its results are
        // still there when coming back (Android only does this by itself when the screen was
        // opened from the launcher, not e.g. after the first-run setup or a share)
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                moveTaskToBack(true);
            }
        });
        // Back closes the open queue first, like other sheets (added later, so it goes first)
        OnBackPressedCallback closeQueue = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                sheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, closeQueue);
        sheet.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull View view, int state) {
                closeQueue.setEnabled(state == BottomSheetBehavior.STATE_EXPANDED);
                queueHeader.setStateDescription(getString(state == BottomSheetBehavior.STATE_EXPANDED
                        ? R.string.queue_expanded : R.string.queue_collapsed_state));
                if (state == BottomSheetBehavior.STATE_EXPANDED || state == BottomSheetBehavior.STATE_COLLAPSED) {
                    fadeQueueContent(state == BottomSheetBehavior.STATE_EXPANDED ? 1 : 0);
                }
                updateListPadding();
            }

            @Override
            public void onSlide(@NonNull View view, float offset) {
                fadeQueueContent(offset);
            }
        });
        queueHeader.setOnClickListener(v -> sheet.setState(sheet.getState() == BottomSheetBehavior.STATE_EXPANDED
                ? BottomSheetBehavior.STATE_COLLAPSED : BottomSheetBehavior.STATE_EXPANDED));
        queueHeader.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updatePeek());
        queueClear.setOnClickListener(v -> queue.clearFinished());
        cardPlay.setOnClickListener(v -> {
            if (focused != null) {
                openTrack(focused.lastDownloaded());
            }
        });
        cardAction.setOnClickListener(v -> {
            if (focused == null) {
                return;
            }
            if (focused.state().finished() && !downloading()) {
                queue.clearFinished(); // dismiss
            } else {
                queue.stopAll();
            }
        });

        queue.addListener(queueListener);
    }

    /** The queue's title and list fade in as the sheet is dragged up. */
    private void fadeQueueContent(float offset) {
        float alpha = Math.max(0, Math.min(1, offset));
        queueTitleRow.setAlpha(alpha);
        queueList.setAlpha(alpha);
    }

    /** The collapsed sheet shows the header above the navigation bar. */
    private void updatePeek() {
        int peek = queueHeader.getHeight() + navigationInset;
        if (queueHeader.getHeight() > 0 && sheet.getPeekHeight() != peek) {
            sheet.setPeekHeight(peek);
        }
        updateListPadding();
    }

    private static final long PROGRESS_TICK_MILLIS = 500;

    /** Redraws the bar's estimated progress while a song downloads. */
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (focused != null && focused.state() == DownloadQueue.State.DOWNLOADING && !isDestroyed()) {
                showFocused(focused, DownloadQueue.progress(queueItems, queue.now()));
                root.postDelayed(this, PROGRESS_TICK_MILLIS);
            }
        }
    };

    /** Called by the queue, on whichever thread changed it. */
    private void onQueueChanged(List<DownloadQueue.Item> items) {
        ui(() -> {
            if (!isDestroyed()) {
                showQueue(items);
            }
        });
    }

    private void showQueue(List<DownloadQueue.Item> items) {
        queueItems = items;
        results.setQueue(items);
        queueAdapter.submitList(items);
        if (items.isEmpty()) {
            focused = null;
            sheet.setHideable(true);
            sheet.setState(BottomSheetBehavior.STATE_HIDDEN);
            return;
        }
        if (sheet.getState() == BottomSheetBehavior.STATE_HIDDEN) {
            sheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
        // While there is something to show, the bar can't be swiped away (dismiss it with ✕)
        sheet.setHideable(false);

        // The bar follows the running song, then whatever comes next, then the last one
        DownloadQueue.Item focus = null;
        DownloadQueue.Item next = null;
        boolean anyFinished = false;
        for (DownloadQueue.Item item : items) {
            if (item.state() == DownloadQueue.State.DOWNLOADING) {
                focus = item;
            } else if (!item.state().finished()) {
                if (next == null) {
                    next = item;
                }
            } else {
                anyFinished = true;
            }
        }
        if (focus == null) {
            focus = next != null ? next : items.get(items.size() - 1);
        }
        showFocused(focus, DownloadQueue.progress(items, queue.now()));
        // The estimate moves while a song downloads, without the queue changing
        root.removeCallbacks(progressTicker);
        if (focus.state() == DownloadQueue.State.DOWNLOADING) {
            root.postDelayed(progressTicker, PROGRESS_TICK_MILLIS);
        }
        queueClear.setEnabled(anyFinished);
    }

    /**
     * Fills the collapsed bar: the current song with its cover, and the whole queue's
     * progress ("3 of 12" songs, and the progress line).
     */
    private void showFocused(DownloadQueue.Item item, DownloadQueue.Progress progress) {
        DownloadQueue.Item previous = focused;
        focused = item;
        boolean allFinished = progress.total() > 0 && progress.finished() == progress.total()
                && item.state().finished();
        // Redrawn twice a second while downloading: only touch what changed
        setText(cardTitle, item.result().name());
        if (item.state() == DownloadQueue.State.DOWNLOADING && !item.cancelRequested()
                && !item.result().artists().isEmpty()) {
            // "Daft Punk · Finding audio…": the song's real step, not an estimate
            setText(cardSubtitle, getString(R.string.queue_track, item.result().artists(),
                    QueueAdapter.status(this, item)));
        } else if (allFinished) {
            setText(cardSubtitle, progress.failed() > 0
                    ? getString(R.string.queue_done_failed, progress.done(), progress.failed())
                    : getString(R.string.queue_all_done));
        } else {
            setText(cardSubtitle, QueueAdapter.status(this, item));
        }

        // Songs finished of songs queued, like "3 of 12"
        setText(cardCount, progress.total() > 0
                ? getString(R.string.track_count, progress.finished(), progress.total()) : "");
        cardCount.setContentDescription(progress.total() > 0
                ? getString(R.string.queue_count_description, progress.finished(), progress.total()) : null);
        boolean known = progress.total() > 0;
        if (cardProgress.isIndeterminate() == known) {
            // Switching mode needs the indicator hidden first
            cardProgress.setVisibility(View.INVISIBLE);
            cardProgress.setIndeterminate(!known);
        }
        // INVISIBLE rather than GONE keeps the bar's height, so the sheet doesn't jump
        cardProgress.setVisibility(allFinished ? View.INVISIBLE : View.VISIBLE);
        if (known && cardProgress.getProgress() != progress.percent()) {
            cardProgress.setProgressCompat(progress.percent(), true);
        }
        cardPercent.setVisibility(allFinished ? View.INVISIBLE : View.VISIBLE);
        setText(cardPercent, known ? getString(R.string.percent, progress.percent()) : "");

        if (allFinished) {
            cardStateIcon.setImageResource(progress.failed() > 0 ? R.drawable.ic_warning : R.drawable.ic_check);
            cardStateIcon.setVisibility(View.VISIBLE);
        } else {
            cardStateIcon.setVisibility(View.GONE);
        }
        cardPlay.setVisibility(allFinished && item.lastDownloaded() != null ? View.VISIBLE : View.GONE);
        cardAction.setEnabled(true);
        cardAction.setContentDescription(getString(allFinished ? R.string.dismiss : R.string.queue_stop_all));

        if (previous == null || !previous.result().thumbnailUrl().equals(item.result().thumbnailUrl())) {
            cardCover.setImageDrawable(null);
            long id = item.id();
            thumbnails.load(item.result().thumbnailUrl(), bitmap -> {
                if (focused != null && focused.id() == id) {
                    cardCover.setImageBitmap(bitmap);
                }
            });
        }
    }

    /** Sets a text only if it differs, so a redraw tick doesn't relayout the bar. */
    private static void setText(TextView view, CharSequence text) {
        if (!text.toString().contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    /** Why a download failed, with a button to copy it for a bug report. */
    private void showProblem(DownloadQueue.Item item) {
        String title = getString(item.error() != null ? R.string.download_failed : R.string.failed_tracks);
        String details = item.error() != null ? item.error() : String.join("\n\n", item.failures());
        new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(details)
                .setNeutralButton(R.string.copy_error, (d, w) -> ErrorClipboard.copy(this, title, details))
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    /** Shows the music folder in the Files app (or whichever file manager handles folders). */
    private void openMusicFolder() {
        Uri tree = ((MuzlibApplication) getApplication()).libraryFolder().tree();
        if (tree == null) {
            // App storage (Android/data) is closed to file managers since Android 11
            snackbar(Snackbar.make(root, R.string.folder_in_app_storage, Snackbar.LENGTH_LONG)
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
            snackbar(Snackbar.make(root, R.string.no_file_manager, Snackbar.LENGTH_LONG));
        }
    }

    /** Opens a downloaded track (a file path in app storage, or a content URI) in a music player. */
    private void openTrack(String location) {
        if (location == null) {
            return;
        }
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
        // Downloads go on: the queue belongs to the app, not to this screen
        if (queue != null) {
            queue.removeListener(queueListener);
            root.removeCallbacks(progressTicker);
        }
        searchWorker.shutdownNow();
        if (thumbnails != null) {
            thumbnails.shutdown();
        }
        super.onDestroy();
    }
}
