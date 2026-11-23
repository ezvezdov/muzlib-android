package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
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
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An artist's page, like in music players: their picture as a big rounded card, their name in
 * big letters, pills with how many albums, singles and songs they have, one row with
 * "Download all" and the sort button, then carousels of their
 * "Albums & EPs" and "Singles" (each with "See all") and their songs, in the chosen order. The top bar shows their name once the big one has scrolled away. The download queue
 * is at the bottom.
 */
public class ArtistActivity extends AppCompatActivity {

    static void open(Context context, SearchResult artist) {
        context.startActivity(ResultIntents.put(new Intent(context, ArtistActivity.class), artist));
    }

    /** The picture card's height follows the picture's shape, within these limits. */
    private static final int MIN_PICTURE_DP = 220;
    private static final int MAX_PICTURE_DP = 480;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private MusicDownloader downloader;
    private ThumbnailLoader thumbnails;
    private QueueSheet queueSheet;
    private Preferences preferences;
    private SearchResult artist;
    private View root;
    private RecyclerView list;
    private MaterialToolbar toolbar;
    private final Header header = new Header();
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
        root = findViewById(R.id.main);
        list = findViewById(R.id.browse_list);
        setUpToolbar();

        queueSheet = new QueueSheet(this, root, thumbnails);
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
                updateTitle();
            }
        });
        queueSheet.setOnQueueChanged(songs::setQueue);
        queueSheet.setOnBottomSpaceChanged(this::updateListPadding);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            queueSheet.applyInsets(bars);
            updateListPadding();
            return insets;
        });

        // The small picture from the search while the large one loads
        thumbnails.load(artist.thumbnailUrl(), bitmap -> {
            if (!largePicture) {
                header.picture(bitmap);
            }
        });
        load();
    }

    private void setUpToolbar() {
        toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        // Share as an icon next to the menu (⋮), which has Open in YouTube Music
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_share) {
                ResultIntents.share(this, artist);
                return true;
            }
            if (item.getItemId() == R.id.action_open_youtube_music) {
                ResultIntents.open(this, artist);
                return true;
            }
            return false;
        });
        Menu menu = toolbar.getMenu();
        menu.findItem(R.id.action_share).setVisible(!artist.link().isEmpty());
        menu.findItem(R.id.action_open_youtube_music).setVisible(!artist.link().isEmpty());
    }

    /** The top bar shows the artist's name once the big one has scrolled out of sight. */
    private void updateTitle() {
        View top = list.getLayoutManager() == null ? null : list.getLayoutManager().findViewByPosition(0);
        View name = top == null ? null : top.findViewById(R.id.artist_name);
        boolean nameVisible = name != null && top.getTop() + name.getBottom() > 0;
        CharSequence title = nameVisible ? "" : artist.name();
        if (!title.toString().contentEquals(toolbar.getTitle() == null ? "" : toolbar.getTitle())) {
            toolbar.setTitle(title);
        }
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
        header.loading();
        worker.execute(() -> {
            try {
                ArtistPage found = downloader.artistPage(artist);
                ArtistPages.put(artist.id(), found);
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        page = found;
                        if (!found.imageUrl().isEmpty()) {
                            largePicture = true;
                            thumbnails.load(found.imageUrl(), header::picture);
                        }
                        show();
                    }
                });
            } catch (MuzlibException e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        header.failed(e.getMessage());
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
        header.loaded(sorted);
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

    /** The picture card, name, count pills, buttons and a status line; the list's first row. */
    private final class Header extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private ArtistPage shown;
        private Bitmap pictureBitmap;
        private boolean busy;
        private String error;

        void picture(Bitmap bitmap) {
            pictureBitmap = bitmap;
            notifyItemChanged(0);
        }

        void loading() {
            busy = true;
            error = null;
            notifyItemChanged(0);
        }

        void loaded(ArtistPage loaded) {
            shown = loaded;
            busy = false;
            error = null;
            notifyItemChanged(0);
        }

        void failed(String message) {
            busy = false;
            error = message;
            notifyItemChanged(0);
        }

        @Override
        public int getItemCount() {
            return 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_artist_header, parent, false);
            ((TextView) view.findViewById(R.id.artist_name)).setText(artist.name());
            view.findViewById(R.id.artist_download_all).setOnClickListener(v -> queueSheet.add(artist));
            view.findViewById(R.id.artist_sort).setOnClickListener(v ->
                    SortSheet.show(ArtistActivity.this, artist.name(), preferences.releaseSort(), sort -> {
                        preferences.setReleaseSort(sort);
                        show();
                    }));
            return new RecyclerView.ViewHolder(view) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            View view = holder.itemView;
            bindPicture(view);

            ChipGroup counts = view.findViewById(R.id.artist_counts);
            counts.removeAllViews();
            if (shown != null) {
                addCount(counts, R.plurals.artist_albums, shown.albums().size());
                addCount(counts, R.plurals.artist_singles, shown.singles().size());
                addCount(counts, R.plurals.artist_songs, shown.songs().size());
            }
            counts.setVisibility(counts.getChildCount() > 0 ? View.VISIBLE : View.GONE);

            boolean empty = shown != null && shown.releaseCount() + shown.songs().size() == 0;
            MaterialButton sort = view.findViewById(R.id.artist_sort);
            ListRows.Sort.show(sort, preferences.releaseSort());
            // Only worth it with more than one thing to put in order
            sort.setVisibility(shown != null && shown.releaseCount() + shown.songs().size() > 1 ? View.VISIBLE : View.GONE);
            view.<Button>findViewById(R.id.artist_download_all).setEnabled(shown != null && !empty);
            view.findViewById(R.id.artist_busy).setVisibility(busy ? View.VISIBLE : View.GONE);
            TextView status = view.findViewById(R.id.artist_status);
            String text = error != null ? getString(R.string.browse_failed) + "\n" + error
                    : empty ? getString(R.string.browse_empty) : null;
            status.setText(text);
            status.setVisibility(text == null ? View.GONE : View.VISIBLE);
            Button copy = view.findViewById(R.id.artist_copy_error);
            copy.setVisibility(error == null ? View.GONE : View.VISIBLE);
            String details = error;
            copy.setOnClickListener(v -> ErrorClipboard.copy(ArtistActivity.this, getString(R.string.browse_failed), details));
        }

        /**
         * Shows the picture in a card as tall as its shape needs, so it's cropped as little as
         * possible: about square for an artist photo, shorter for a wide banner.
         */
        private void bindPicture(View view) {
            ImageView picture = view.findViewById(R.id.artist_picture);
            if (pictureBitmap == null) {
                return;
            }
            picture.setImageBitmap(pictureBitmap);
            int width = list.getWidth() - view.getPaddingStart() - view.getPaddingEnd();
            if (width <= 0) {
                return;
            }
            float density = getResources().getDisplayMetrics().density;
            int height = width * pictureBitmap.getHeight() / Math.max(1, pictureBitmap.getWidth());
            height = Math.max((int) (MIN_PICTURE_DP * density), Math.min((int) (MAX_PICTURE_DP * density), height));
            ViewGroup.LayoutParams params = picture.getLayoutParams();
            if (params.height != height) {
                params.height = height;
                picture.setLayoutParams(params);
            }
        }

        private void addCount(ChipGroup group, int plural, int count) {
            if (count == 0) {
                return;
            }
            TextView pill = (TextView) LayoutInflater.from(group.getContext())
                    .inflate(R.layout.item_count_pill, group, false);
            pill.setText(getResources().getQuantityString(plural, count, count));
            group.addView(pill);
        }
    }
}
