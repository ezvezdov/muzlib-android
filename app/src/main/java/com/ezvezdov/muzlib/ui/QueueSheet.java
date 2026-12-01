package com.ezvezdov.muzlib.ui;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

/**
 * The download queue at the bottom of a screen ({@code view_queue_sheet}, included in a
 * CoordinatorLayout): collapsed it's a bar with the current song and the queue's progress,
 * tapped or dragged up it lists the whole queue. Every screen that can download has one, so
 * the queue stays in sight while browsing; they all show the app's one {@link DownloadQueue}.
 *
 * <p>Also adds results to the queue ({@link #add}), asking first for an artist's discography.
 */
final class QueueSheet {

    private static final long PROGRESS_TICK_MILLIS = 500;

    private final AppCompatActivity activity;
    private final View root;
    private final ThumbnailLoader thumbnails;
    private final Preferences preferences;
    private final DownloadQueue queue;
    private final DownloadQueue.Listener queueListener = this::onQueueChanged;
    private Consumer<List<DownloadQueue.Item>> onQueueChanged = items -> { };
    private Runnable onBottomSpaceChanged = () -> { };
    private List<DownloadQueue.Item> items = List.of();
    /** The download the collapsed bar shows, or null. */
    private DownloadQueue.Item focused;
    private int navigationInset;
    private int statusInset;

    private final View sheetView;
    private final BottomSheetBehavior<View> sheet;
    private final View header;
    private final View titleRow;
    private final RecyclerView list;
    private final QueueAdapter adapter;
    private final Button clear;
    private final ShapeableImageView cover;
    private final ImageView stateIcon;
    private final TextView title;
    private final TextView subtitle;
    private final TextView count;
    private final LinearProgressIndicator progress;
    private final TextView percent;
    private final Button play;
    private final Button action;

    /** Redraws the bar's estimated progress while a song downloads. */
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (focused != null && focused.state() == DownloadQueue.State.DOWNLOADING && !activity.isDestroyed()) {
                showFocused(focused, DownloadQueue.progress(items, queue.now()));
                root.postDelayed(this, PROGRESS_TICK_MILLIS);
            }
        }
    };

    /**
     * Call after registering the screen's own Back handling, so closing the open queue
     * comes first.
     *
     * @param root the CoordinatorLayout the sheet is included in
     */
    QueueSheet(AppCompatActivity activity, View root, ThumbnailLoader thumbnails) {
        this.activity = activity;
        this.root = root;
        this.thumbnails = thumbnails;
        this.preferences = new Preferences(activity);
        this.queue = ((MuzlibApplication) activity.getApplication()).downloadQueue();
        sheetView = root.findViewById(R.id.queue_sheet);
        header = root.findViewById(R.id.queue_header);
        titleRow = root.findViewById(R.id.queue_title_row);
        list = root.findViewById(R.id.queue_list);
        clear = root.findViewById(R.id.queue_clear);
        cover = root.findViewById(R.id.download_cover);
        stateIcon = root.findViewById(R.id.download_state_icon);
        title = root.findViewById(R.id.download_title);
        subtitle = root.findViewById(R.id.download_subtitle);
        count = root.findViewById(R.id.download_count);
        progress = root.findViewById(R.id.download_progress);
        percent = root.findViewById(R.id.download_percent);
        play = root.findViewById(R.id.download_play);
        action = root.findViewById(R.id.download_action);

        adapter = new QueueAdapter(thumbnails, new QueueAdapter.Actions() {
            @Override
            public void remove(DownloadQueue.Item item) {
                queue.remove(item.id());
            }

            @Override
            public void showProblem(DownloadQueue.Item item) {
                QueueSheet.this.showProblem(item);
            }

            @Override
            public void play(DownloadQueue.Item item) {
                openTrack(item.lastDownloaded());
            }
        });
        list.setLayoutManager(new LinearLayoutManager(activity));
        list.setAdapter(adapter);
        // Progress redraws rows many times a second; the change animation would make them blink
        list.setItemAnimator(null);

        sheet = BottomSheetBehavior.from(sheetView);
        sheet.setState(BottomSheetBehavior.STATE_HIDDEN);
        // Back closes the open queue first, like other sheets
        OnBackPressedCallback closeQueue = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                sheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, closeQueue);
        sheet.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull View view, int state) {
                closeQueue.setEnabled(state == BottomSheetBehavior.STATE_EXPANDED);
                ViewCompat.setStateDescription(header, activity.getString(state == BottomSheetBehavior.STATE_EXPANDED
                        ? R.string.queue_expanded : R.string.queue_collapsed_state));
                if (state == BottomSheetBehavior.STATE_EXPANDED || state == BottomSheetBehavior.STATE_COLLAPSED) {
                    fade(state == BottomSheetBehavior.STATE_EXPANDED ? 1 : 0);
                }
                onBottomSpaceChanged.run();
            }

            @Override
            public void onSlide(@NonNull View view, float offset) {
                fade(offset);
            }
        });
        header.setOnClickListener(v -> sheet.setState(sheet.getState() == BottomSheetBehavior.STATE_EXPANDED
                ? BottomSheetBehavior.STATE_COLLAPSED : BottomSheetBehavior.STATE_EXPANDED));
        header.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updatePeek());
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitHeight());
        clear.setOnClickListener(v -> queue.clearFinished());
        play.setOnClickListener(v -> {
            if (focused != null) {
                openTrack(focused.lastDownloaded());
            }
        });
        action.setOnClickListener(v -> {
            if (focused == null) {
                return;
            }
            if (focused.state().finished() && !downloading()) {
                queue.clearFinished(); // dismiss
            } else {
                queue.stopAll();
            }
        });

        queue.addListener(queueListener);
    }

    /** Called with the whole queue whenever it changes (on the main thread). */
    void setOnQueueChanged(Consumer<List<DownloadQueue.Item>> listener) {
        onQueueChanged = listener;
        listener.accept(items);
    }

    /** Called when the space the collapsed sheet covers changes; see {@link #bottomSpace()}. */
    void setOnBottomSpaceChanged(Runnable listener) {
        onBottomSpaceChanged = listener;
    }

    /** How much of the screen's bottom the collapsed bar covers (0 when hidden). */
    int bottomSpace() {
        return sheet.getState() == BottomSheetBehavior.STATE_HIDDEN ? 0 : sheet.getPeekHeight();
    }

    /** The screen's system bar insets, from its insets listener. */
    void applyInsets(Insets bars) {
        navigationInset = bars.bottom;
        statusInset = bars.top;
        list.setPadding(0, 0, 0, bars.bottom);
        fitHeight();
        updatePeek();
    }

    /** Must be called from the screen's onDestroy. Downloads go on: the queue belongs to the app. */
    void destroy() {
        queue.removeListener(queueListener);
        root.removeCallbacks(progressTicker);
    }

    // ---- Adding ----

    /** Adds a result to the queue; a whole discography is a big download, so it asks first. */
    void add(SearchResult result) {
        if (result.type() == SearchType.ARTIST) {
            new MaterialAlertDialogBuilder(activity)
                    .setIcon(R.drawable.ic_download)
                    .setTitle(activity.getString(R.string.confirm_artist_title, result.name()))
                    .setMessage(R.string.confirm_artist_body)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.download, (d, w) -> enqueue(result))
                    .show();
        } else {
            enqueue(result);
        }
    }

    private void enqueue(SearchResult result) {
        askForNotifications();
        boolean busy = downloading();
        queue.add(result, preferences.audioFormat());
        if (busy) {
            snackbar(Snackbar.make(root, R.string.queue_added, Snackbar.LENGTH_LONG)
                    .setAction(R.string.queue_show, v -> sheet.setState(BottomSheetBehavior.STATE_EXPANDED)));
        }
    }

    /**
     * Downloads go on in the background with a progress notification (DownloadWorker);
     * Android 13+ shows it only with permission, so the first download asks, once.
     */
    private void askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || preferences.askedNotifications()
                || ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        preferences.setAskedNotifications();
        ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
    }

    boolean downloading() {
        for (DownloadQueue.Item item : items) {
            if (!item.state().finished()) {
                return true;
            }
        }
        return false;
    }

    /** Shows a snackbar above the collapsed queue bar, so it doesn't cover it. */
    void snackbar(Snackbar snackbar) {
        if (sheet.getState() == BottomSheetBehavior.STATE_COLLAPSED) {
            snackbar.setAnchorView(sheetView);
        }
        snackbar.show();
    }

    // ---- Layout ----

    /** The queue's title and list fade in as the sheet is dragged up. */
    private void fade(float offset) {
        float alpha = Math.max(0, Math.min(1, offset));
        titleRow.setAlpha(alpha);
        list.setAlpha(alpha);
    }

    /** The collapsed sheet shows the header above the navigation bar. */
    private void updatePeek() {
        int peek = header.getHeight() + navigationInset;
        if (header.getHeight() > 0 && sheet.getPeekHeight() != peek) {
            sheet.setPeekHeight(peek);
        }
        onBottomSpaceChanged.run();
    }

    /**
     * Opened, the queue reaches up to the status bar. Done with the sheet's height: the
     * bottom sheet behaviour ignores a top margin.
     */
    private void fitHeight() {
        int height = root.getHeight() - statusInset;
        ViewGroup.LayoutParams params = sheetView.getLayoutParams();
        if (root.getHeight() > 0 && params.height != height) {
            params.height = height;
            // May be called during layout
            sheetView.post(() -> sheetView.setLayoutParams(params));
        }
    }

    // ---- Showing the queue ----

    /** Called by the queue, on whichever thread changed it. */
    private void onQueueChanged(List<DownloadQueue.Item> changed) {
        activity.runOnUiThread(() -> {
            if (!activity.isDestroyed()) {
                show(changed);
            }
        });
    }

    private void show(List<DownloadQueue.Item> changed) {
        items = changed;
        onQueueChanged.accept(changed);
        adapter.submitList(changed);
        if (changed.isEmpty()) {
            focused = null;
            sheet.setHideable(true);
            sheet.setState(BottomSheetBehavior.STATE_HIDDEN);
            return;
        }
        if (sheet.getState() == BottomSheetBehavior.STATE_HIDDEN) {
            sheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
        // While there is something to show, the bar can't be swiped away (dismiss it with ✕)
        sheet.setHideable(false);

        // The bar follows the running song, then whatever comes next, then the last one
        DownloadQueue.Item focus = null;
        DownloadQueue.Item next = null;
        boolean anyFinished = false;
        for (DownloadQueue.Item item : changed) {
            if (item.state() == DownloadQueue.State.DOWNLOADING) {
                focus = item;
            } else if (!item.state().finished()) {
                if (next == null) {
                    next = item;
                }
            } else {
                anyFinished = true;
            }
        }
        if (focus == null) {
            focus = next != null ? next : changed.get(changed.size() - 1);
        }
        showFocused(focus, DownloadQueue.progress(changed, queue.now()));
        // The estimate moves while a song downloads, without the queue changing
        root.removeCallbacks(progressTicker);
        if (focus.state() == DownloadQueue.State.DOWNLOADING) {
            root.postDelayed(progressTicker, PROGRESS_TICK_MILLIS);
        }
        clear.setEnabled(anyFinished);
    }

    /**
     * Fills the collapsed bar: the current song with its cover, and the whole queue's
     * progress ("3 of 12" songs, and the progress line).
     */
    private void showFocused(DownloadQueue.Item item, DownloadQueue.Progress queueProgress) {
        DownloadQueue.Item previous = focused;
        focused = item;
        boolean allFinished = queueProgress.total() > 0 && queueProgress.finished() == queueProgress.total()
                && item.state().finished();
        // Redrawn twice a second while downloading: only touch what changed
        setText(title, item.result().name());
        if (item.state() == DownloadQueue.State.DOWNLOADING && !item.cancelRequested()
                && !item.result().artists().isEmpty()) {
            // "Daft Punk · Finding audio…": the song's real step, not an estimate
            setText(subtitle, activity.getString(R.string.queue_track, item.result().artists(),
                    QueueAdapter.status(activity, item)));
        } else if (allFinished) {
            setText(subtitle, queueProgress.failed() > 0
                    ? activity.getString(R.string.queue_done_failed, queueProgress.done(), queueProgress.failed())
                    : activity.getString(R.string.queue_all_done));
        } else {
            setText(subtitle, QueueAdapter.status(activity, item));
        }

        // Songs finished of songs queued, like "3 of 12"
        boolean known = queueProgress.total() > 0;
        setText(count, known
                ? activity.getString(R.string.track_count, queueProgress.finished(), queueProgress.total()) : "");
        count.setContentDescription(known ? activity.getResources().getQuantityString(R.plurals.queue_count_description,
                queueProgress.total(), queueProgress.finished(), queueProgress.total()) : null);
        if (progress.isIndeterminate() == known) {
            // Switching mode needs the indicator hidden first
            progress.setVisibility(View.INVISIBLE);
            progress.setIndeterminate(!known);
        }
        // INVISIBLE rather than GONE keeps the bar's height, so the sheet doesn't jump
        progress.setVisibility(allFinished ? View.INVISIBLE : View.VISIBLE);
        if (known && progress.getProgress() != queueProgress.percent()) {
            progress.setProgressCompat(queueProgress.percent(), true);
        }
        percent.setVisibility(allFinished ? View.INVISIBLE : View.VISIBLE);
        setText(percent, known ? activity.getString(R.string.percent, queueProgress.percent()) : "");

        if (allFinished) {
            stateIcon.setImageResource(queueProgress.failed() > 0 ? R.drawable.ic_warning : R.drawable.ic_check);
            stateIcon.setVisibility(View.VISIBLE);
        } else {
            stateIcon.setVisibility(View.GONE);
        }
        play.setVisibility(allFinished && item.lastDownloaded() != null ? View.VISIBLE : View.GONE);
        action.setContentDescription(activity.getString(allFinished ? R.string.dismiss : R.string.queue_stop_all));

        if (previous == null || !previous.result().thumbnailUrl().equals(item.result().thumbnailUrl())) {
            cover.setImageDrawable(null);
            long id = item.id();
            thumbnails.load(item.result().thumbnailUrl(), bitmap -> {
                if (focused != null && focused.id() == id) {
                    cover.setImageBitmap(bitmap);
                }
            });
        }
    }

    /** Sets a text only if it differs, so a redraw tick doesn't relayout the bar. */
    private static void setText(TextView view, CharSequence text) {
        if (!text.toString().contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    /** Why a download failed, with Try again and a button to copy it for a bug report. */
    private void showProblem(DownloadQueue.Item item) {
        String problemTitle = activity.getString(item.error() != null ? R.string.download_failed : R.string.failed_tracks);
        String details = item.error() != null ? item.error() : String.join("\n\n", item.failures());
        new MaterialAlertDialogBuilder(activity)
                .setTitle(problemTitle)
                .setMessage(details)
                .setNeutralButton(R.string.copy_error, (d, w) -> ErrorClipboard.copy(activity, problemTitle, details))
                .setNegativeButton(R.string.close, null)
                .setPositiveButton(R.string.try_again, (d, w) -> queue.retry(item.id()))
                .show();
    }

    /** Opens a downloaded track (a file path in app storage, or a content URI) in a music player. */
    private void openTrack(String location) {
        if (location == null) {
            return;
        }
        Uri uri = location.startsWith("content:") ? Uri.parse(location)
                : FileProvider.getUriForFile(activity, activity.getPackageName() + ".files", new File(location));
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "audio/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.open_music)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.no_player, Toast.LENGTH_SHORT).show();
        }
    }
}
