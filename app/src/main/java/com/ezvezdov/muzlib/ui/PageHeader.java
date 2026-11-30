package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The top of an artist, album or list page, as the list's first row so it scrolls away with
 * it: a picture as a big rounded card, the name in big letters, fact pills ("12 Albums & EPs"),
 * one row with "Download all" and the sort button, and a loading or error line. Every page
 * looks the same this way; parts a page doesn't set stay hidden.
 */
final class PageHeader extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** The picture card's height follows the picture's shape, within these limits. */
    private static final int MIN_PICTURE_DP = 220;
    private static final int MAX_PICTURE_DP = 480;

    private final Context context;
    private final String title;
    private Bitmap picture;
    private boolean hasPicture;
    private List<String> pills = List.of();
    private Runnable onDownloadAll;
    private boolean downloadAllEnabled;
    private List<SearchResult> artists = List.of();
    private ThumbnailLoader artistPhotos;
    private Consumer<SearchResult> onArtist;
    private Supplier<ReleaseSort> sort;
    private Runnable onSort;
    private boolean busy;
    private String status;
    private String error;

    PageHeader(Context context, String title) {
        this.context = context;
        this.title = title;
    }

    /** Shows a picture card (from the start, so the page doesn't jump when it loads). */
    PageHeader withPicture() {
        hasPicture = true;
        return this;
    }

    PageHeader withDownloadAll(Runnable action) {
        onDownloadAll = action;
        return this;
    }

    /** Shows the sort button with the current order; {@code action} opens the sort sheet. */
    PageHeader withSort(Supplier<ReleaseSort> current, Runnable action) {
        sort = current;
        onSort = action;
        return this;
    }

    /** Shows a card for each of the album's artists; tapping one calls {@code onOpen}. */
    void setArtists(List<SearchResult> albumArtists, ThumbnailLoader thumbnails, Consumer<SearchResult> onOpen) {
        artists = albumArtists;
        artistPhotos = thumbnails;
        onArtist = onOpen;
        notifyItemChanged(0);
    }

    void setPicture(Bitmap bitmap) {
        picture = bitmap;
        notifyItemChanged(0);
    }

    /** The facts in pills; also enables "Download all" when there's something to download. */
    void setLoaded(List<String> facts, boolean somethingToDownload) {
        pills = facts;
        downloadAllEnabled = somethingToDownload;
        busy = false;
        error = null;
        status = somethingToDownload ? null : context.getString(R.string.browse_empty);
        notifyItemChanged(0);
    }

    void setLoading() {
        busy = true;
        error = null;
        status = null;
        notifyItemChanged(0);
    }

    void setFailed(String message) {
        busy = false;
        error = message;
        status = context.getString(R.string.browse_failed);
        notifyItemChanged(0);
    }

    /** Redraws the sort button after the order changed. */
    void sortChanged() {
        notifyItemChanged(0);
    }

    @Override
    public int getItemCount() {
        return 1;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_page_header, parent, false);
        TextView titleView = view.findViewById(R.id.page_title);
        titleView.setText(title);
        // A title too long for one line scrolls sideways (marquee runs only while selected)
        titleView.setSelected(true);
        view.findViewById(R.id.page_picture).setVisibility(hasPicture ? View.VISIBLE : View.GONE);
        View downloadAll = view.findViewById(R.id.page_download_all);
        downloadAll.setVisibility(onDownloadAll != null ? View.VISIBLE : View.GONE);
        downloadAll.setOnClickListener(v -> onDownloadAll.run());
        view.findViewById(R.id.page_sort).setOnClickListener(v -> onSort.run());
        if (!hasPicture) {
            // Without a picture the title starts the page
            ((ViewGroup.MarginLayoutParams) titleView.getLayoutParams()).topMargin = 0;
        }
        return new RecyclerView.ViewHolder(view) {
        };
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        View view = holder.itemView;
        if (hasPicture) {
            bindPicture(view);
        }

        ChipGroup group = view.findViewById(R.id.page_pills);
        group.removeAllViews();
        for (String pill : pills) {
            TextView pillView = (TextView) LayoutInflater.from(context).inflate(R.layout.item_count_pill, group, false);
            pillView.setText(pill);
            group.addView(pillView);
        }
        group.setVisibility(pills.isEmpty() ? View.GONE : View.VISIBLE);

        bindArtists(view);
        view.<Button>findViewById(R.id.page_download_all).setEnabled(downloadAllEnabled);
        MaterialButton sortButton = view.findViewById(R.id.page_sort);
        // Only once there's something to put in order
        boolean showSort = sort != null && downloadAllEnabled;
        sortButton.setVisibility(showSort ? View.VISIBLE : View.GONE);
        if (showSort) {
            SortSheet.showOn(sortButton, sort.get());
        }
        view.findViewById(R.id.page_actions).setVisibility(onDownloadAll != null || showSort ? View.VISIBLE : View.GONE);

        view.findViewById(R.id.page_busy).setVisibility(busy ? View.VISIBLE : View.GONE);
        TextView statusView = view.findViewById(R.id.page_status);
        statusView.setText(error == null ? status : status + "\n" + error);
        statusView.setVisibility(status == null ? View.GONE : View.VISIBLE);
        Button copy = view.findViewById(R.id.page_copy_error);
        copy.setVisibility(error == null ? View.GONE : View.VISIBLE);
        String problem = status;
        String details = error;
        copy.setOnClickListener(v -> ErrorClipboard.copy(context, problem, details));
    }

    private void bindArtists(View view) {
        ViewGroup cards = view.findViewById(R.id.page_artists);
        cards.setVisibility(artists.isEmpty() ? View.GONE : View.VISIBLE);
        // Rebuilt only when the artists change, so photos don't flicker on every redraw
        if (artists.equals(cards.getTag())) {
            return;
        }
        cards.setTag(artists);
        cards.removeAllViews();
        for (SearchResult artist : artists) {
            View card = LayoutInflater.from(context).inflate(R.layout.item_artist_card, cards, false);
            ((ViewGroup.MarginLayoutParams) card.getLayoutParams()).topMargin =
                    (int) ((cards.getChildCount() == 0 ? 16 : 8) * context.getResources().getDisplayMetrics().density);
            bindArtist(card, artist);
            cards.addView(card);
        }
    }

    private void bindArtist(View card, SearchResult artist) {
        ((TextView) card.findViewById(R.id.page_artist_name)).setText(artist.name());
        card.setContentDescription(context.getString(R.string.type_artist) + ", " + artist.name());
        card.setOnClickListener(v -> onArtist.accept(artist));
        ImageView photo = card.findViewById(R.id.page_artist_photo);
        String url = Pictures.sized(artist.thumbnailUrl(), 256);
        if (url != null && !url.equals(photo.getTag())) {
            photo.setTag(url);
            artistPhotos.load(url, bitmap -> {
                if (url.equals(photo.getTag())) {
                    photo.setImageBitmap(bitmap);
                }
            });
        }
    }

    /**
     * Shows the picture in a card as tall as its shape needs, so it's cropped as little as
     * possible: square for an album cover or artist photo, shorter for a wide banner.
     */
    private void bindPicture(View view) {
        ImageView pictureView = view.findViewById(R.id.page_picture);
        if (picture == null) {
            return;
        }
        pictureView.setImageBitmap(picture);
        View parent = (View) view.getParent();
        int width = (parent != null ? parent.getWidth() : context.getResources().getDisplayMetrics().widthPixels)
                - view.getPaddingStart() - view.getPaddingEnd();
        if (width <= 0) {
            return;
        }
        float density = context.getResources().getDisplayMetrics().density;
        int height = width * picture.getHeight() / Math.max(1, picture.getWidth());
        height = Math.max((int) (MIN_PICTURE_DP * density), Math.min((int) (MAX_PICTURE_DP * density), height));
        ViewGroup.LayoutParams params = pictureView.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            pictureView.setLayoutParams(params);
        }
    }

    /**
     * Shows {@code title} in the top bar only once the page's big title has scrolled out of
     * sight. Call from the list's scroll listener.
     */
    static void updateToolbarTitle(RecyclerView list, MaterialToolbar toolbar, String title) {
        View top = list.getLayoutManager() == null ? null : list.getLayoutManager().findViewByPosition(0);
        View name = top == null ? null : top.findViewById(R.id.page_title);
        boolean nameVisible = name != null && top.getTop() + name.getBottom() > 0;
        CharSequence shown = nameVisible ? "" : title;
        CharSequence current = toolbar.getTitle() == null ? "" : toolbar.getTitle();
        if (!shown.toString().contentEquals(current)) {
            toolbar.setTitle(shown);
        }
    }
}
