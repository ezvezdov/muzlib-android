package com.ezvezdov.muzlib.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Search results as Material 3 list items; artists get round pictures, songs and albums square covers. */
final class ResultsAdapter extends RecyclerView.Adapter<ResultsAdapter.Holder> {

    private final List<SearchResult> items = new ArrayList<>();
    private final Set<String> downloaded = new HashSet<>();
    private final ThumbnailLoader thumbnails;
    private final Consumer<SearchResult> onDownload;
    private String downloadingId;

    ResultsAdapter(ThumbnailLoader thumbnails, Consumer<SearchResult> onDownload) {
        this.thumbnails = thumbnails;
        this.onDownload = onDownload;
    }

    void submit(List<SearchResult> results) {
        items.clear();
        items.addAll(results);
        notifyDataSetChanged();
    }

    /** Marks the result being downloaded, or none with null. */
    void setDownloading(String id) {
        refresh(downloadingId);
        downloadingId = id;
        refresh(id);
    }

    void markDownloaded(String id) {
        downloaded.add(id);
        refresh(id);
    }

    private void refresh(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id().equals(id)) {
                notifyItemChanged(i);
            }
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_result, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        SearchResult result = items.get(position);
        holder.bind(result, result.id().equals(downloadingId), downloaded.contains(result.id()));
    }

    final class Holder extends RecyclerView.ViewHolder {
        private final ShapeableImageView cover;
        private final TextView title;
        private final TextView subtitle;
        private final MaterialButton download;
        private final View busy;
        private String coverUrl;

        Holder(View view) {
            super(view);
            cover = view.findViewById(R.id.cover);
            title = view.findViewById(R.id.title);
            subtitle = view.findViewById(R.id.subtitle);
            download = view.findViewById(R.id.download);
            busy = view.findViewById(R.id.busy);
        }

        void bind(SearchResult result, boolean downloading, boolean done) {
            View view = itemView;
            title.setText(result.name());
            subtitle.setText(subtitle(view, result));

            float radius = view.getResources().getDimension(result.type() == SearchType.ARTIST
                    ? R.dimen.cover_radius_round : R.dimen.cover_radius);
            cover.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(radius).build());
            cover.setImageDrawable(null);
            coverUrl = result.thumbnailUrl();
            String url = coverUrl;
            thumbnails.load(url, bitmap -> {
                // The holder may have been recycled for another result meanwhile
                if (url != null && url.equals(coverUrl)) {
                    cover.setImageBitmap(bitmap);
                }
            });

            busy.setVisibility(downloading ? View.VISIBLE : View.GONE);
            download.setVisibility(downloading ? View.INVISIBLE : View.VISIBLE);
            download.setEnabled(!done);
            download.setIconResource(done ? R.drawable.ic_check : R.drawable.ic_download);
            download.setContentDescription(view.getContext().getString(R.string.download_item, result.name()));
            download.setOnClickListener(v -> onDownload.accept(result));
            view.setOnClickListener(done || downloading ? null : v -> onDownload.accept(result));
            view.setClickable(!done && !downloading);
        }
    }

    /** Second line, like YouTube Music: "Song • Artist • Album", "Album • Artist", "Artist". */
    static String subtitle(View view, SearchResult result) {
        String separator = view.getContext().getString(R.string.subtitle_separator);
        StringBuilder text = new StringBuilder();
        switch (result.type()) {
            case SONG -> {
                text.append(view.getContext().getString(R.string.type_song));
                append(text, separator, result.artists());
                append(text, separator, result.album());
            }
            case ALBUM -> {
                text.append(view.getContext().getString(R.string.type_album));
                append(text, separator, result.artists());
            }
            case ARTIST -> text.append(view.getContext().getString(R.string.type_artist));
        }
        return text.toString();
    }

    private static void append(StringBuilder text, String separator, String value) {
        if (value != null && !value.isEmpty()) {
            text.append(separator).append(value);
        }
    }
}
