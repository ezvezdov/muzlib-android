package com.ezvezdov.muzlib.ui;

import android.annotation.SuppressLint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One list row holding a titled carousel of big covers, e.g. an artist's albums, with
 * "See all". Shows the first few releases; hidden while it has none.
 */
final class CarouselRow extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** How many releases the carousel shows; "See all" lists every one. */
    private static final int SHOWN = 12;

    private final String title;
    private final ThumbnailLoader thumbnails;
    private final Consumer<SearchResult> onOpen;
    private final Runnable onSeeAll;
    private final Covers covers = new Covers();
    private boolean visible;
    private int total;

    CarouselRow(String title, ThumbnailLoader thumbnails, Consumer<SearchResult> onOpen, Runnable onSeeAll) {
        this.title = title;
        this.thumbnails = thumbnails;
        this.onOpen = onOpen;
        this.onSeeAll = onSeeAll;
    }

    void submit(List<SearchResult> releases) {
        total = releases.size();
        covers.submit(releases.subList(0, Math.min(SHOWN, releases.size())));
        boolean show = !releases.isEmpty();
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
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_carousel, parent, false);
        ((TextView) view.findViewById(R.id.carousel_title)).setText(title);
        view.findViewById(R.id.carousel_see_all).setOnClickListener(v -> onSeeAll.run());
        RecyclerView list = view.findViewById(R.id.carousel_list);
        list.setLayoutManager(new LinearLayoutManager(parent.getContext(), LinearLayoutManager.HORIZONTAL, false));
        // Only sideways: a vertical swipe starting on the carousel must scroll the page (and
        // collapse a header above it) as if it started anywhere else
        list.setNestedScrollingEnabled(false);
        list.setAdapter(covers);
        return new RecyclerView.ViewHolder(view) {
        };
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        View seeAll = holder.itemView.findViewById(R.id.carousel_see_all);
        seeAll.setContentDescription(holder.itemView.getContext().getString(R.string.see_all_of, title));
        // Nothing more to see when the carousel already shows everything
        seeAll.setVisibility(total > SHOWN ? View.VISIBLE : View.INVISIBLE);
    }

    /** The covers inside the carousel. */
    private final class Covers extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<SearchResult> items = new ArrayList<>();

        @SuppressLint("NotifyDataSetChanged") // the whole list is replaced
        void submit(List<SearchResult> releases) {
            items.clear();
            items.addAll(releases);
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_carousel_album, parent, false)) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            SearchResult release = items.get(position);
            View view = holder.itemView;
            ((TextView) view.findViewById(R.id.carousel_name)).setText(release.name());
            ((TextView) view.findViewById(R.id.carousel_info)).setText(release.info());
            ImageView cover = view.findViewById(R.id.carousel_cover);
            cover.setImageDrawable(null);
            String url = Pictures.medium(release.thumbnailUrl());
            cover.setTag(url);
            thumbnails.load(url, bitmap -> {
                // The view may show another release by now
                if (url.equals(cover.getTag())) {
                    cover.setImageBitmap(bitmap);
                }
            });
            view.setContentDescription(release.name() + ", " + release.info());
            view.setOnClickListener(v -> onOpen.accept(release));
        }
    }
}
