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
import com.ezvezdov.muzlib.core.AlbumPage;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.Ranked;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.MaterialToolbar;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An album's page, laid out like an artist's (see {@link PageHeader}): its cover as a big
 * rounded card, its name in big letters, pills with its year and number of songs, a card
 * for each of its artists (opening their page), a big
 * "Download all", and its songs, numbered. Songs open their details and can be downloaded one
 * by one. The top bar has Share and Open in YouTube Music. The download queue is at the bottom.
 */
public class BrowseActivity extends AppCompatActivity {

    /** Opens the page of an album, or of an artist ({@link ArtistActivity}). */
    static void open(Context context, SearchResult result) {
        if (result.type() == SearchType.ARTIST) {
            ArtistActivity.open(context, result);
            return;
        }
        context.startActivity(ResultIntents.put(new Intent(context, BrowseActivity.class), result));
    }

    /** The results of ranked items, in their order. */
    static List<SearchResult> results(List<Ranked> items) {
        List<SearchResult> results = new ArrayList<>(items.size());
        for (Ranked item : items) {
            results.add(item.result());
        }
        return results;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MusicDownloader downloader;
    private ThumbnailLoader thumbnails;
    private QueueSheet queueSheet;
    private SearchResult album;
    private PageHeader header;
    private ResultsAdapter songs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        album = ResultIntents.get(getIntent());
        if (album == null || album.type() != SearchType.ALBUM) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_browse);
        findViewById(R.id.browse_busy).setVisibility(View.GONE);
        downloader = ((MuzlibApplication) getApplication()).downloader();
        thumbnails = new ThumbnailLoader();
        RecyclerView list = findViewById(R.id.browse_list);
        MaterialToolbar toolbar = Pages.setUpToolbar(this, album);

        queueSheet = new QueueSheet(this, findViewById(R.id.main), thumbnails);
        header = new PageHeader(this, album.name())
                .withPicture()
                .withDownloadAll(() -> queueSheet.add(album));
        songs = new ResultsAdapter(thumbnails, queueSheet::add, this::onOpened);
        songs.setNumbered(true);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new ConcatAdapter(header, songs));
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                PageHeader.updateToolbarTitle(list, toolbar, album.name());
            }
        });
        queueSheet.setOnQueueChanged(songs::setQueue);
        Pages.keepListClear(this, list, queueSheet);

        thumbnails.load(Pictures.large(album.thumbnailUrl()), header::setPicture);
        load();
    }

    /** A song opens its details. */
    private void onOpened(SearchResult song) {
        SongSheet.show(this, song, thumbnails, queueSheet::add, album);
    }

    private void load() {
        header.setLoading();
        worker.execute(() -> {
            try {
                AlbumPage page = downloader.albumPage(album);
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        songs.submit(page.songs());
                        header.setArtists(page.artists(), thumbnails, artist -> ArtistActivity.open(this, artist));
                        // "2001", "14 Songs"; the artists have their own cards
                        List<String> pills = new ArrayList<>();
                        if (page.year() > 0) {
                            pills.add(String.valueOf(page.year()));
                        }
                        Pages.addCount(this, pills, R.plurals.artist_songs, page.songs().size());
                        header.setLoaded(pills, !page.songs().isEmpty());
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
