package com.ezvezdov.muzlib.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Search results as Material 3 list items; artists get round pictures, songs and albums square covers. */
final class ResultsAdapter extends RecyclerView.Adapter<ResultsAdapter.Holder> {

    private final List<SearchResult> items = new ArrayList<>();
    /** Results downloaded since the screen opened; stays after the queue is cleared. */
    private final Set<String> downloaded = new HashSet<>();
    /** Waiting and downloading results, by result id. */
    private Map<String, DownloadQueue.State> queued = new HashMap<>();
    private final ThumbnailLoader thumbnails;
    private final Consumer<SearchResult> onDownload;

    ResultsAdapter(ThumbnailLoader thumbnails, Consumer<SearchResult> onDownload) {
        this.thumbnails = thumbnails;
        this.onDownload = onDownload;
    }

    void submit(List<SearchResult> results) {
        items.clear();
        items.addAll(results);
        notifyDataSetChanged();
    }

    /** Shows which results are waiting, downloading or done, from the download queue. */
    void setQueue(List<DownloadQueue.Item> queue) {
        Map<String, DownloadQueue.State> states = new HashMap<>();
        // Albums and artists are queued as their songs: they're busy while any of them is,
        // and downloaded once all of them are
        Map<String, Boolean> sourcesDone = new HashMap<>();
        for (DownloadQueue.Item item : queue) {
            String id = item.result().id();
            DownloadQueue.State state = item.state();
            if (state == DownloadQueue.State.DONE) {
                downloaded.add(id);
            } else if (!state.finished()) {
                states.put(id, state == DownloadQueue.State.ADDING ? DownloadQueue.State.DOWNLOADING : state);
            }
            String source = item.source();
            if (source != null) {
                sourcesDone.merge(source, state == DownloadQueue.State.DONE, Boolean::logicalAnd);
                if (!state.finished()) {
                    states.merge(source, state, (a, b) ->
                            a == DownloadQueue.State.DOWNLOADING ? a : b);
                }
            }
        }
        sourcesDone.forEach((source, done) -> {
            if (done) {
                downloaded.add(source);
            }
        });
        Map<String, DownloadQueue.State> previous = queued;
        queued = states;
        for (int i = 0; i < items.size(); i++) {
            String id = items.get(i).id();
            if (previous.get(id) != states.get(id) || (previous.containsKey(id) && downloaded.contains(id))) {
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
        holder.bind(result, queued.get(result.id()), downloaded.contains(result.id()));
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

        void bind(SearchResult result, DownloadQueue.State state, boolean done) {
            boolean downloading = state == DownloadQueue.State.DOWNLOADING;
            boolean waiting = state == DownloadQueue.State.QUEUED;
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
            boolean available = !done && state == null;
            download.setEnabled(available);
            download.setIconResource(waiting ? R.drawable.ic_schedule : done ? R.drawable.ic_check : R.drawable.ic_download);
            download.setContentDescription(view.getContext().getString(R.string.download_item, result.name()));
            download.setOnClickListener(v -> onDownload.accept(result));
            view.setOnClickListener(available ? v -> onDownload.accept(result) : null);
            view.setClickable(available);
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
