package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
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
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.Ranked;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.shape.RelativeCornerSize;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An album's page (its songs, numbered) or an artist's page, like in music apps: carousels of
 * their "Albums & EPs" and "Singles" (big covers) and a list of their songs, all in the order
 * chosen here or on "See all". Songs open their details, releases their album page; anything can be
 * downloaded on its own, or everything at once with "Download all". The download queue is at
 * the bottom, as on the search screen.
 */
public class BrowseActivity extends AppCompatActivity {

    /** Opens the page of an album or an artist. */
    static void open(Context context, SearchResult result) {
        context.startActivity(ResultIntents.put(new Intent(context, BrowseActivity.class), result));
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MusicDownloader downloader;
    private ThumbnailLoader thumbnails;
    private QueueSheet queueSheet;
    private Preferences preferences;
    private SearchResult page;
    private View root;
    private RecyclerView list;
    private LinearProgressIndicator busy;
    private final Header header = new Header();
    /** An album's songs, or an artist's songs. */
    private ResultsAdapter songs;
    private CarouselRow albums;
    private CarouselRow singles;
    /** "Songs", on an artist page. */
    private ListRows.Title songsTitle;
    /** The order of an artist's albums, singles and songs (shared with "See all"). */
    private ListRows.Sort sortRow;
    /** The artist page as loaded, and the order its carousels are shown in. */
    private ArtistPage artistPage;
    private ReleaseSort shownSort;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        page = ResultIntents.get(getIntent());
        if (page == null || page.type() == SearchType.SONG) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_browse);
        downloader = ((MuzlibApplication) getApplication()).downloader();
        preferences = new Preferences(this);
        thumbnails = new ThumbnailLoader();
        root = findViewById(R.id.main);
        list = findViewById(R.id.browse_list);
        busy = findViewById(R.id.browse_busy);
        setUpToolbar();

        queueSheet = new QueueSheet(this, root, thumbnails);
        songs = new ResultsAdapter(thumbnails, queueSheet::add, this::onRowOpened);
        list.setLayoutManager(new LinearLayoutManager(this));
        if (page.type() == SearchType.ALBUM) {
            songs.setNumbered(true);
            list.setAdapter(new ConcatAdapter(header, songs));
        } else {
            albums = new CarouselRow(getString(R.string.section_albums), thumbnails, this::onRowOpened,
                    () -> ReleaseListActivity.open(this, page, ReleaseListActivity.ALBUMS));
            singles = new CarouselRow(getString(R.string.section_singles), thumbnails, this::onRowOpened,
                    () -> ReleaseListActivity.open(this, page, ReleaseListActivity.SINGLES));
            songsTitle = new ListRows.Title(getString(R.string.section_songs));
            sortRow = new ListRows.Sort(page.name(), preferences::releaseSort, sort -> {
                preferences.setReleaseSort(sort);
                showArtist();
            });
            list.setAdapter(new ConcatAdapter(header, sortRow, albums, singles, songsTitle, songs));
        }
        queueSheet.setOnQueueChanged(songs::setQueue);
        queueSheet.setOnBottomSpaceChanged(this::updateListPadding);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            queueSheet.applyInsets(bars);
            updateListPadding();
            return insets;
        });

        load();
    }

    private void setUpToolbar() {
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(page.name());
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_share) {
                ResultIntents.share(this, page);
                return true;
            }
            if (item.getItemId() == R.id.action_open_youtube_music) {
                ResultIntents.open(this, page);
                return true;
            }
            return false;
        });
        boolean hasLink = !page.link().isEmpty();
        toolbar.getMenu().findItem(R.id.action_share).setVisible(hasLink);
        toolbar.getMenu().findItem(R.id.action_open_youtube_music).setVisible(hasLink);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // "See all" may have changed the order the carousels follow
        if (artistPage != null && shownSort != preferences.releaseSort()) {
            showArtist();
        }
    }

    /** A song opens its details; a release opens its album page. */
    private void onRowOpened(SearchResult result) {
        if (result.type() == SearchType.SONG) {
            SongSheet.show(this, result, thumbnails, queueSheet::add);
        } else {
            open(this, result);
        }
    }

    private void load() {
        busy.setVisibility(View.VISIBLE);
        header.status(getString(R.string.browse_loading), null);
        worker.execute(() -> {
            try {
                if (page.type() == SearchType.ALBUM) {
                    List<SearchResult> tracks = downloader.tracks(page);
                    runOnUiThread(() -> {
                        if (!isDestroyed()) {
                            busy.setVisibility(View.INVISIBLE);
                            songs.submit(tracks);
                            header.loadedAlbum(tracks.size());
                        }
                    });
                } else {
                    ArtistPage found = downloader.artistPage(page);
                    ArtistPages.put(page.id(), found);
                    runOnUiThread(() -> {
                        if (!isDestroyed()) {
                            busy.setVisibility(View.INVISIBLE);
                            artistPage = found;
                            showArtist();
                        }
                    });
                }
            } catch (MuzlibException e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        busy.setVisibility(View.INVISIBLE);
                        header.status(getString(R.string.browse_failed), e.getMessage());
                    }
                });
            }
        });
    }

    private void showArtist() {
        shownSort = preferences.releaseSort();
        ArtistPage sorted = artistPage.sorted(shownSort);
        albums.submit(results(sorted.albums()));
        singles.submit(results(sorted.singles()));
        songs.submit(results(sorted.songs()));
        songsTitle.setVisible(!sorted.songs().isEmpty());
        sortRow.setVisible(sorted.releaseCount() > 1);
        header.loadedArtist(sorted.albums().size(), sorted.singles().size(), sorted.songs().size());
    }

    static List<SearchResult> results(List<Ranked> items) {
        List<SearchResult> results = new ArrayList<>(items.size());
        for (Ranked item : items) {
            results.add(item.result());
        }
        return results;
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

    /** The page's header, as the list's first row so it scrolls away with it. */
    private final class Header extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        /** "Daft Punk • 14 songs" or "12 albums & EPs • 25 singles", once loaded. */
        private String summary;
        private boolean loaded;
        private String status;
        private String error;

        void status(String text, String errorDetails) {
            status = text;
            error = errorDetails;
            notifyItemChanged(0);
        }

        void loadedAlbum(int songCount) {
            summary = join(page.artists(), getResources().getQuantityString(R.plurals.browse_songs, songCount, songCount));
            finish(songCount);
        }

        void loadedArtist(int albumCount, int singleCount, int songCount) {
            summary = join(
                    albumCount > 0 ? getResources().getQuantityString(R.plurals.browse_albums, albumCount, albumCount) : "",
                    singleCount > 0 ? getResources().getQuantityString(R.plurals.browse_singles, singleCount, singleCount) : "");
            finish(albumCount + singleCount + songCount);
        }

        private void finish(int count) {
            loaded = count > 0;
            status = count == 0 ? getString(R.string.browse_empty) : null;
            error = null;
            notifyItemChanged(0);
        }

        @Override
        public int getItemCount() {
            return 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_browse_header, parent, false);
            ShapeableImageView cover = view.findViewById(R.id.browse_cover);
            if (page.type() == SearchType.ARTIST) {
                // Artists get round pictures, as in the result list
                cover.setShapeAppearanceModel(ShapeAppearanceModel.builder()
                        .setAllCornerSizes(new RelativeCornerSize(0.5f)).build());
            }
            thumbnails.load(page.thumbnailUrl(), cover::setImageBitmap);
            ((TextView) view.findViewById(R.id.browse_name)).setText(page.name());
            view.findViewById(R.id.browse_download_all).setOnClickListener(v -> queueSheet.add(page));
            return new RecyclerView.ViewHolder(view) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            View view = holder.itemView;
            TextView summaryView = view.findViewById(R.id.browse_summary);
            String text = summary != null ? summary
                    : page.type() == SearchType.ALBUM ? page.artists() : getString(R.string.type_artist);
            summaryView.setText(text);
            summaryView.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);

            Button downloadAll = view.findViewById(R.id.browse_download_all);
            downloadAll.setEnabled(loaded);
            TextView statusView = view.findViewById(R.id.browse_status);
            statusView.setText(error == null ? status : status + "\n" + error);
            statusView.setVisibility(status == null ? View.GONE : View.VISIBLE);
            Button copy = view.findViewById(R.id.browse_copy_error);
            copy.setVisibility(error == null ? View.GONE : View.VISIBLE);
            String title = status;
            String details = error;
            copy.setOnClickListener(v -> ErrorClipboard.copy(BrowseActivity.this, title, details));
        }

        private String join(String first, String second) {
            if (second.isEmpty()) {
                return first;
            }
            return first.isEmpty() ? second : first + getString(R.string.subtitle_separator) + second;
        }
    }
}
