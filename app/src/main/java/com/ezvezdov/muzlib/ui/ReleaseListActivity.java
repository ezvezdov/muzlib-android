package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ArtistPage;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.Ranked;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "See all" of an artist page: every album and EP, or every single, in a list with a sort
 * button (the same remembered order as the artist page's carousels).
 */
public class ReleaseListActivity extends AppCompatActivity {

    static final String ALBUMS = "albums";
    static final String SINGLES = "singles";
    private static final String EXTRA_SECTION = "section";

    static void open(Context context, SearchResult artist, String section) {
        context.startActivity(ResultIntents.put(new Intent(context, ReleaseListActivity.class), artist)
                .putExtra(EXTRA_SECTION, section));
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ThumbnailLoader thumbnails;
    private QueueSheet queueSheet;
    private Preferences preferences;
    private SearchResult artist;
    private boolean singles;
    private View root;
    private RecyclerView list;
    private LinearProgressIndicator busy;
    private ResultsAdapter rows;
    private ListRows.Sort sortRow;
    private List<Ranked> releases;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        artist = ResultIntents.get(getIntent());
        if (artist == null) {
            finish();
            return;
        }
        singles = SINGLES.equals(getIntent().getStringExtra(EXTRA_SECTION));
        EdgeToEdge.enable(this);
        // The same screen layout as an album or artist page
        setContentView(R.layout.activity_browse);
        preferences = new Preferences(this);
        thumbnails = new ThumbnailLoader();
        root = findViewById(R.id.main);
        list = findViewById(R.id.browse_list);
        busy = findViewById(R.id.browse_busy);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(singles ? R.string.section_singles : R.string.section_albums);
        toolbar.setSubtitle(artist.name());
        toolbar.getMenu().clear();
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        queueSheet = new QueueSheet(this, root, thumbnails);
        rows = new ResultsAdapter(thumbnails, queueSheet::add, release -> BrowseActivity.open(this, release));
        sortRow = new ListRows.Sort(getString(singles ? R.string.section_singles : R.string.section_albums),
                preferences::releaseSort, sort -> {
            preferences.setReleaseSort(sort);
            show();
            list.scrollToPosition(0);
        });
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new ConcatAdapter(sortRow, rows));
        queueSheet.setOnQueueChanged(rows::setQueue);
        queueSheet.setOnBottomSpaceChanged(this::updateListPadding);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            queueSheet.applyInsets(bars);
            updateListPadding();
            return insets;
        });

        ArtistPage page = ArtistPages.get(artist.id());
        if (page != null) {
            showPage(page);
        } else {
            load(); // the app was restarted since the artist page was opened
        }
    }

    private void load() {
        busy.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            try {
                ArtistPage page = ((MuzlibApplication) getApplication()).downloader().artistPage(artist);
                ArtistPages.put(artist.id(), page);
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        showPage(page);
                    }
                });
            } catch (MuzlibException e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        busy.setVisibility(View.INVISIBLE);
                        queueSheet.snackbar(Snackbar.make(root, getString(R.string.browse_failed) + ": " + e.getMessage(),
                                Snackbar.LENGTH_LONG));
                    }
                });
            }
        });
    }

    private void showPage(ArtistPage page) {
        busy.setVisibility(View.INVISIBLE);
        releases = singles ? page.singles() : page.albums();
        show();
    }

    private void show() {
        if (releases == null) {
            return;
        }
        ReleaseSort sort = preferences.releaseSort();
        rows.submit(BrowseActivity.results(sort.sort(releases)));
        sortRow.setVisible(releases.size() > 1);
    }

    private void updateListPadding() {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        int system = insets == null ? 0 : insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
        int padding = Math.max(queueSheet.bottomSpace(), system);
        if (list.getPaddingBottom() != padding) {
            // Called from layout listeners; changing padding inside the layout pass would relayout twice
            list.post(() -> list.setPadding(0, list.getPaddingTop(), 0, padding));
        }
    }

    @Override
    protected void onDestroy() {
        if (queueSheet != null) {
            queueSheet.destroy();
        }
        worker.shutdownNow();
        if (thumbnails != null) {
            thumbnails.shutdown();
        }
        super.onDestroy();
    }
}
