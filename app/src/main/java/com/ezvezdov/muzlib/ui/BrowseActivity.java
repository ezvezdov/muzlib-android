package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.EdgeToEdge;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ArtistReleases;
import com.ezvezdov.muzlib.core.Release;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.shape.RelativeCornerSize;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An album's page (its songs, numbered) or an artist's page (their "Albums & EPs" and
 * "Singles", each newest first), like in music apps. Songs open their details, releases open their album page; every row can be
 * downloaded on its own, or everything at once with "Download all". The download queue is
 * at the bottom, as on the search screen.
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
    private SearchResult page;
    private View root;
    private RecyclerView list;
    private LinearProgressIndicator busy;
    /** An album's songs, or an artist's albums and EPs. */
    private ResultsAdapter rows;
    /** An artist's singles; empty on an album page. */
    private ResultsAdapter singles;
    private Section albumsTitle;
    private Section singlesTitle;
    private final SortRow sortRow = new SortRow();
    private Preferences preferences;
    /** An artist's releases as loaded; shown in {@link #sort}. */
    private ArtistReleases releases;
    private ReleaseSort sort;
    private final Header header = new Header();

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
        sort = preferences.releaseSort();
        thumbnails = new ThumbnailLoader();
        root = findViewById(R.id.main);
        list = findViewById(R.id.browse_list);
        busy = findViewById(R.id.browse_busy);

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

        queueSheet = new QueueSheet(this, root, thumbnails);
        rows = new ResultsAdapter(thumbnails, queueSheet::add, this::onRowOpened);
        rows.setNumbered(page.type() == SearchType.ALBUM);
        singles = new ResultsAdapter(thumbnails, queueSheet::add, this::onRowOpened);
        albumsTitle = new Section(getString(R.string.section_albums));
        singlesTitle = new Section(getString(R.string.section_singles));
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(new ConcatAdapter(header, sortRow, albumsTitle, rows, singlesTitle, singles));
        queueSheet.setOnQueueChanged(items -> {
            rows.setQueue(items);
            singles.setQueue(items);
        });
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

    /** A song opens its details; a release (on an artist's page) opens its album page. */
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
                    List<SearchResult> songs = downloader.tracks(page);
                    runOnUiThread(() -> show(songs, List.of(), songs.size()));
                } else {
                    ArtistReleases found = downloader.releases(page);
                    runOnUiThread(() -> {
                        releases = found;
                        showReleases();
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

    /** Shows the artist's releases in the chosen order. */
    private void showReleases() {
        ArtistReleases sorted = releases.sorted(sort);
        show(albums(sorted.albums()), albums(sorted.singles()), sorted.size());
        sortRow.setVisible(sorted.size() > 1);
    }

    private static List<SearchResult> albums(List<Release> releases) {
        List<SearchResult> albums = new ArrayList<>(releases.size());
        for (Release release : releases) {
            albums.add(release.album());
        }
        return albums;
    }

    private static final ReleaseSort[] SORTS = ReleaseSort.values();

    private String label(ReleaseSort order) {
        return getString(switch (order) {
            case NEWEST -> R.string.sort_newest;
            case OLDEST -> R.string.sort_oldest;
            case MOST_POPULAR -> R.string.sort_most_popular;
            case LEAST_POPULAR -> R.string.sort_least_popular;
            case A_TO_Z -> R.string.sort_a_to_z;
            case Z_TO_A -> R.string.sort_z_to_a;
        });
    }

    /** Offers the orders; the choice is remembered for every artist page. */
    private void chooseSort() {
        String[] labels = new String[SORTS.length];
        for (int i = 0; i < SORTS.length; i++) {
            labels[i] = label(SORTS[i]);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sort_title)
                .setSingleChoiceItems(labels, sort.ordinal(), (dialog, which) -> {
                    sort = SORTS[which];
                    preferences.setReleaseSort(sort);
                    showReleases();
                    list.scrollToPosition(0);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void show(List<SearchResult> first, List<SearchResult> second, int total) {
        if (isDestroyed()) {
            return;
        }
        busy.setVisibility(View.INVISIBLE);
        rows.submit(first);
        singles.submit(second);
        // Section titles only on an artist page, and only over sections with something in them
        boolean artist = page.type() == SearchType.ARTIST;
        albumsTitle.setVisible(artist && !first.isEmpty());
        singlesTitle.setVisible(artist && !second.isEmpty());
        header.loaded(total, first.size(), second.size());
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
        private int count = -1;
        private int albumCount;
        private int singleCount;
        private String status;
        private String error;

        void status(String text, String errorDetails) {
            status = text;
            error = errorDetails;
            notifyItemChanged(0);
        }

        void loaded(int found, int albums, int singles) {
            count = found;
            albumCount = albums;
            singleCount = singles;
            status = found == 0 ? getString(R.string.browse_empty) : null;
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
            TextView summary = view.findViewById(R.id.browse_summary);
            String what;
            if (page.type() == SearchType.ALBUM) {
                what = count < 0 ? page.artists() : join(page.artists(),
                        getResources().getQuantityString(R.plurals.browse_songs, count, count));
            } else {
                // "11 albums & EPs • 26 singles"
                what = count < 0 ? getString(R.string.type_artist) : join(
                        albumCount > 0 ? getResources().getQuantityString(R.plurals.browse_albums, albumCount, albumCount) : "",
                        singleCount > 0 ? getResources().getQuantityString(R.plurals.browse_singles, singleCount, singleCount) : "");
            }
            summary.setText(what);
            summary.setVisibility(what.isEmpty() ? View.GONE : View.VISIBLE);

            Button downloadAll = view.findViewById(R.id.browse_download_all);
            downloadAll.setEnabled(count > 0);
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

    /** The sort button over an artist's releases, e.g. "Newest first". */
    private final class SortRow extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private boolean visible;

        void setVisible(boolean show) {
            if (show != visible) {
                visible = show;
                if (show) {
                    notifyItemInserted(0);
                } else {
                    notifyItemRemoved(0);
                }
            } else if (show) {
                notifyItemChanged(0);
            }
        }

        @Override
        public int getItemCount() {
            return visible ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_sort, parent, false);
            view.findViewById(R.id.sort_button).setOnClickListener(v -> chooseSort());
            return new RecyclerView.ViewHolder(view) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Button button = holder.itemView.findViewById(R.id.sort_button);
            button.setText(label(sort));
            button.setContentDescription(getString(R.string.sort_description, label(sort)));
        }
    }

    /** A section title row ("Albums & EPs", "Singles"), shown only while it has something under it. */
    private static final class Section extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final String title;
        private boolean visible;

        Section(String title) {
            this.title = title;
        }

        void setVisible(boolean show) {
            if (show != visible) {
                visible = show;
                if (show) {
                    notifyItemInserted(0);
                } else {
                    notifyItemRemoved(0);
                }
            }
        }

        @Override
        public int getItemCount() {
            return visible ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TextView view = (TextView) LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_section, parent, false);
            return new RecyclerView.ViewHolder(view) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ((TextView) holder.itemView).setText(title);
        }
    }
}
