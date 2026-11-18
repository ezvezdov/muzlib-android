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
import com.google.android.material.color.MaterialColors;
import com.google.android.material.imageview.ShapeableImageView;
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
                if (item.retrying()) {
                    return context.getString(R.string.queue_retrying);
                }
                if (item.step() == null) {
                    return context.getString(R.string.queue_preparing);
                }
                switch (item.step()) {
                    case FINDING_AUDIO:
                        return context.getString(R.string.queue_finding_audio);
                    case DOWNLOADING:
                        return item.stepPercent() >= 0
                                ? context.getString(R.string.queue_downloading_percent, item.stepPercent())
                                : context.getString(R.string.queue_downloading);
                    case CONVERTING:
                        return context.getString(R.string.queue_converting);
                    case TAGGING:
                        return context.getString(R.string.queue_tagging);
                    case SAVING:
                        return context.getString(R.string.queue_saving);
                    default:
                        return context.getString(R.string.queue_preparing);
                }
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
        private final MaterialButton action;
        private String coverUrl;

        Holder(View view) {
            super(view);
            cover = view.findViewById(R.id.queue_cover);
            title = view.findViewById(R.id.queue_title);
            status = view.findViewById(R.id.queue_status);
            action = view.findViewById(R.id.queue_action);
        }

        void bind(DownloadQueue.Item item) {
            Context context = itemView.getContext();
            String name = item.result().name();
            title.setText(name);
            status.setText(status(context, item));
            // The running song stands out by its coloured step text ("Downloading… 45%")
            boolean active = item.state() == DownloadQueue.State.DOWNLOADING || item.state() == DownloadQueue.State.ADDING;
            status.setTextColor(MaterialColors.getColor(status, active
                    ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOnSurfaceVariant));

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
