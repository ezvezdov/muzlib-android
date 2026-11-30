package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ArtistPage;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.MaterialToolbar;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An artist's page, like in music players (see {@link PageHeader}): their picture as a big
 * rounded card, their name in big letters, pills with how many albums, singles and songs they
 * have, one row with "Download all" and the sort button, then carousels of their "Albums & EPs"
 * and "Singles" (each with "See all") and their songs, in the chosen order. The top bar has
 * Share and, in its menu, Open in YouTube Music, and shows the name once the big one has
 * scrolled away. The download queue is at the bottom.
 */
public class ArtistActivity extends AppCompatActivity {

    static void open(Context context, SearchResult artist) {
        context.startActivity(ResultIntents.put(new Intent(context, ArtistActivity.class), artist));
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MusicDownloader downloader;
    private ThumbnailLoader thumbnails;
    private QueueSheet queueSheet;
    private Preferences preferences;
    private SearchResult artist;
    private RecyclerView list;
    private PageHeader header;
    private CarouselRow albums;
    private CarouselRow singles;
    private ListRows.Title songsTitle;
    private ResultsAdapter songs;
    /** The page as loaded, and the order it's shown in. */
    private ArtistPage page;
    private ReleaseSort shownSort;
    /** Set once the large picture is asked for, so the small one doesn't replace it. */
    private boolean largePicture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        artist = ResultIntents.get(getIntent());
        if (artist == null || artist.type() != SearchType.ARTIST) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_artist);
        downloader = ((MuzlibApplication) getApplication()).downloader();
        preferences = new Preferences(this);
        thumbnails = new ThumbnailLoader();
        list = findViewById(R.id.browse_list);
        MaterialToolbar toolbar = Pages.setUpToolbar(this, artist);

        queueSheet = new QueueSheet(this, findViewById(R.id.main), thumbnails);
        header = new PageHeader(this, artist.name())
                .withPicture()
                .withDownloadAll(() -> queueSheet.add(artist))
                .withSort(preferences::releaseSort, () ->
                        SortSheet.show(this, artist.name(), preferences.releaseSort(), sort -> {
                            preferences.setReleaseSort(sort);
                            show();
                        }));
        songs = new ResultsAdapter(thumbnails, queueSheet::add, this::onOpened);
        albums = new CarouselRow(getString(R.string.section_albums), thumbnails, this::onOpened,
                () -> ReleaseListActivity.open(this, artist, ReleaseListActivity.ALBUMS));
        singles = new CarouselRow(getString(R.string.section_singles), thumbnails, this::onOpened,
                () -> ReleaseListActivity.open(this, artist, ReleaseListActivity.SINGLES));
        songsTitle = new ListRows.Title(getString(R.string.section_songs));
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new ConcatAdapter(header, albums, singles, songsTitle, songs));
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                PageHeader.updateToolbarTitle(list, toolbar, artist.name());
            }
        });
        queueSheet.setOnQueueChanged(songs::setQueue);
        Pages.keepListClear(this, list, queueSheet);

        // The small picture from the search while the large one loads
        thumbnails.load(artist.thumbnailUrl(), bitmap -> {
            if (!largePicture) {
                header.setPicture(bitmap);
            }
        });
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // "See all" may have changed the order
        if (page != null && shownSort != preferences.releaseSort()) {
            show();
        }
    }

    /** A song opens its details; a release opens its album page. */
    private void onOpened(SearchResult result) {
        if (result.type() == SearchType.SONG) {
            SongSheet.show(this, result, thumbnails, queueSheet::add);
        } else {
            BrowseActivity.open(this, result);
        }
    }

    private void load() {
        header.setLoading();
        worker.execute(() -> {
            try {
                ArtistPage found = downloader.artistPage(artist);
                ArtistPages.put(artist.id(), found);
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        page = found;
                        if (!found.imageUrl().isEmpty()) {
                            largePicture = true;
                            thumbnails.load(found.imageUrl(), header::setPicture);
                        }
                        show();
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

    private void show() {
        shownSort = preferences.releaseSort();
        ArtistPage sorted = page.sorted(shownSort);
        albums.submit(BrowseActivity.results(sorted.albums()));
        singles.submit(BrowseActivity.results(sorted.singles()));
        songs.submit(BrowseActivity.results(sorted.songs()));
        songsTitle.setVisible(!sorted.songs().isEmpty());
        List<String> pills = new ArrayList<>();
        Pages.addCount(this, pills, R.plurals.artist_albums, sorted.albums().size());
        Pages.addCount(this, pills, R.plurals.artist_singles, sorted.singles().size());
        Pages.addCount(this, pills, R.plurals.artist_songs, sorted.songs().size());
        header.setLoaded(pills, sorted.releaseCount() + sorted.songs().size() > 0);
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
