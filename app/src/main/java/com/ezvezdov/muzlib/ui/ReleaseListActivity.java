package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ArtistPage;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.Ranked;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.appbar.MaterialToolbar;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "See all" of an artist page: every album and EP, or every single, laid out like the other
 * pages (see {@link PageHeader}): the section's name in big letters, pills with the artist and
 * how many there are, "Download all" and the sort button (the same remembered order as the
 * artist page), then the list.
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
    private String title;
    private PageHeader header;
    private ResultsAdapter rows;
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
        title = getString(singles ? R.string.section_singles : R.string.section_albums);
        EdgeToEdge.enable(this);
        // The same screen layout as an album page
        setContentView(R.layout.activity_browse);
        findViewById(R.id.browse_busy).setVisibility(View.GONE);
        preferences = new Preferences(this);
        thumbnails = new ThumbnailLoader();
        RecyclerView list = findViewById(R.id.browse_list);
        MaterialToolbar toolbar = Pages.setUpToolbar(this, artist);

        queueSheet = new QueueSheet(this, findViewById(R.id.main), thumbnails);
        header = new PageHeader(this, title)
                .withDownloadAll(this::downloadAll)
                .withSort(preferences::releaseSort, () ->
                        SortSheet.show(this, artist.name() + " · " + title, preferences.releaseSort(), sort -> {
                            preferences.setReleaseSort(sort);
                            show();
                        }));
        rows = new ResultsAdapter(thumbnails, queueSheet::add, release -> BrowseActivity.open(this, release));
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new ConcatAdapter(header, rows));
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                PageHeader.updateToolbarTitle(list, toolbar, title);
            }
        });
        queueSheet.setOnQueueChanged(rows::setQueue);
        Pages.keepListClear(this, list, queueSheet);

        ArtistPage page = ArtistPages.get(artist.id());
        if (page != null) {
            showPage(page);
        } else {
            load(); // the app was restarted since the artist page was opened
        }
    }

    /** Every release in this list goes into the download queue (songs already in it are skipped). */
    private void downloadAll() {
        if (releases != null) {
            for (Ranked release : releases) {
                queueSheet.add(release.result());
            }
        }
    }

    private void load() {
        header.setLoading();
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
                        header.setFailed(e.getMessage());
                    }
                });
            }
        });
    }

    private void showPage(ArtistPage page) {
        releases = singles ? page.singles() : page.albums();
        show();
    }

    private void show() {
        if (releases == null) {
            return;
        }
        rows.submit(BrowseActivity.results(preferences.releaseSort().sort(releases)));
        List<String> pills = new ArrayList<>();
        pills.add(artist.name());
        Pages.addCount(this, pills, singles ? R.plurals.artist_singles : R.plurals.artist_albums, releases.size());
        header.setLoaded(pills, !releases.isEmpty());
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
