package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.function.Consumer;

/** The download queue in the bottom sheet: one row per download, with its state and an action. */
final class QueueAdapter extends ListAdapter<DownloadQueue.Item, QueueAdapter.Holder> {

    /** What the row's button does. */
    interface Actions {
        /** Remove a waiting or stopped item, or stop the running one. */
        void remove(DownloadQueue.Item item);

        /** Show why a download failed. */
        void showProblem(DownloadQueue.Item item);

        /** Play the last track an item downloaded. */
        void play(DownloadQueue.Item item);
    }

    private final ThumbnailLoader thumbnails;
    private final Actions actions;

    QueueAdapter(ThumbnailLoader thumbnails, Actions actions) {
        super(new DiffUtil.ItemCallback<>() {
            @Override
            public boolean areItemsTheSame(@NonNull DownloadQueue.Item a, @NonNull DownloadQueue.Item b) {
                return a.id() == b.id();
            }

            @Override
            public boolean areContentsTheSame(@NonNull DownloadQueue.Item a, @NonNull DownloadQueue.Item b) {
                return a.equals(b);
            }
        });
        this.thumbnails = thumbnails;
        this.actions = actions;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_queue, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        holder.bind(getItem(position));
    }

    /** The second line of a queue row or of the collapsed bar. */
    static String status(Context context, DownloadQueue.Item item) {
        switch (item.state()) {
            case ADDING:
                return context.getString(R.string.queue_adding);
            case QUEUED:
                return context.getString(R.string.queue_waiting);
            case DOWNLOADING:
                if (item.cancelRequested()) {
                    return context.getString(R.string.cancelling);
                }
                if (item.total() > 1) {
                    // A download of several tracks (from an older queue item): name the current one
                    return item.currentTrack().isEmpty() ? context.getString(R.string.retrieving) : item.currentTrack();
                }
                int percent = Math.round(item.trackFraction() * 100);
                return percent > 0 ? context.getString(R.string.queue_downloading_percent, percent)
                        : context.getString(R.string.queue_downloading);
            case DONE:
                return context.getString(R.string.done);
            case FAILED:
                return item.error() != null
                        ? context.getString(R.string.download_failed) + ": " + item.error()
                        : context.getString(R.string.done_with_failures, item.failures().size());
            default:
                return context.getString(R.string.cancelled);
        }
    }

    final class Holder extends RecyclerView.ViewHolder {
        private final ShapeableImageView cover;
        private final TextView title;
        private final TextView status;
        private final LinearProgressIndicator progress;
        private final MaterialButton action;
        private String coverUrl;

        Holder(View view) {
            super(view);
            cover = view.findViewById(R.id.queue_cover);
            title = view.findViewById(R.id.queue_title);
            status = view.findViewById(R.id.queue_status);
            progress = view.findViewById(R.id.queue_progress);
            action = view.findViewById(R.id.queue_action);
        }

        void bind(DownloadQueue.Item item) {
            Context context = itemView.getContext();
            String name = item.result().name();
            title.setText(name);
            String line = status(context, item);
            // Albums and artists are queued as single songs, so a count only helps for longer downloads
            if (item.state() == DownloadQueue.State.DOWNLOADING && item.total() > 1 && !item.cancelRequested()) {
                String count = context.getString(R.string.track_count,
                        Math.min(item.completed() + 1, item.total()), item.total());
                line = item.currentTrack().isEmpty() ? count : context.getString(R.string.queue_track, count, line);
            }
            status.setText(line);

            // Progress updates rebind the row many times; only reload the cover when it changes
            String url = item.result().thumbnailUrl();
            if (url == null || !url.equals(coverUrl)) {
                coverUrl = url;
                float radius = context.getResources().getDimension(item.result().type() == SearchType.ARTIST
                        ? R.dimen.cover_radius_round : R.dimen.cover_radius);
                cover.setShapeAppearanceModel(ShapeAppearanceModel.builder().setAllCornerSizes(radius).build());
                cover.setImageDrawable(null);
                thumbnails.load(url, bitmap -> {
                    if (url != null && url.equals(coverUrl)) {
                        cover.setImageBitmap(bitmap);
                    }
                });
            }

            boolean downloading = item.state() == DownloadQueue.State.DOWNLOADING;
            boolean adding = item.state() == DownloadQueue.State.ADDING;
            progress.setVisibility(downloading || adding ? View.VISIBLE : View.GONE);
            if (downloading || adding) {
                boolean known = downloading && item.total() > 0 && item.trackFraction() > 0;
                if (progress.isIndeterminate() != !known) {
                    // Switching mode needs the indicator hidden first
                    progress.setVisibility(View.INVISIBLE);
                    progress.setIndeterminate(!known);
                    progress.setVisibility(View.VISIBLE);
                }
                if (known) {
                    progress.setProgressCompat(item.percent(), true);
                }
            }

            action.setVisibility(View.VISIBLE);
            action.setEnabled(true);
            switch (item.state()) {
                case ADDING, QUEUED, CANCELLED -> {
                    action.setIconResource(R.drawable.ic_close);
                    action.setContentDescription(context.getString(R.string.queue_remove, name));
                    action.setOnClickListener(v -> actions.remove(item));
                }
                case DOWNLOADING -> {
                    action.setIconResource(R.drawable.ic_close);
                    action.setContentDescription(context.getString(R.string.queue_cancel, name));
                    action.setEnabled(!item.cancelRequested());
                    action.setOnClickListener(v -> actions.remove(item));
                }
                case FAILED -> {
                    action.setIconResource(R.drawable.ic_warning);
                    action.setContentDescription(context.getString(R.string.queue_problem, name));
                    action.setOnClickListener(v -> actions.showProblem(item));
                }
                case DONE -> {
                    if (item.lastDownloaded() != null) {
                        action.setIconResource(R.drawable.ic_play);
                        action.setContentDescription(context.getString(R.string.queue_play, name));
                        action.setOnClickListener(v -> actions.play(item));
                    } else {
                        action.setVisibility(View.INVISIBLE);
                    }
                }
            }
        }
    }
}
