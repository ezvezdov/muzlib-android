package com.ezvezdov.muzlib.ui;

import android.view.Menu;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.appbar.MaterialToolbar;

import java.util.List;

/** What the artist, album and list pages share besides their {@link PageHeader}. */
final class Pages {

    private Pages() {
    }

    /**
     * The page's top bar: Back, Share, and Open in YouTube Music in the menu (both only if the
     * result has a link). It starts without a title; see {@link PageHeader#updateToolbarTitle}.
     */
    static MaterialToolbar setUpToolbar(AppCompatActivity activity, SearchResult result) {
        MaterialToolbar toolbar = activity.findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> activity.getOnBackPressedDispatcher().onBackPressed());
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_share) {
                ResultIntents.share(activity, result);
                return true;
            }
            if (item.getItemId() == R.id.action_open_youtube_music) {
                ResultIntents.open(activity, result);
                return true;
            }
            return false;
        });
        boolean hasLink = result != null && !result.link().isEmpty();
        Menu menu = toolbar.getMenu();
        menu.findItem(R.id.action_share).setVisible(hasLink);
        menu.findItem(R.id.action_open_youtube_music).setVisible(hasLink);
        return toolbar;
    }

    /**
     * Draws behind the system bars and keeps the list's last rows clear of the navigation bar
     * and the collapsed download queue.
     */
    static void keepListClear(AppCompatActivity activity, RecyclerView list, QueueSheet queueSheet) {
        View root = activity.findViewById(R.id.main);
        Runnable pad = () -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
            int system = insets == null ? 0 : insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            int padding = Math.max(queueSheet.bottomSpace(), system);
            if (list.getPaddingBottom() != padding) {
                // Called from layout listeners; changing padding inside the layout pass would relayout twice
                list.post(() -> list.setPadding(0, list.getPaddingTop(), 0, padding));
            }
        };
        queueSheet.setOnBottomSpaceChanged(pad);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);
            queueSheet.applyInsets(bars);
            pad.run();
            return insets;
        });
    }

    /** Adds a pill like "12 Albums & EPs", unless there are none. */
    static void addCount(AppCompatActivity activity, List<String> pills, int plural, int count) {
        if (count > 0) {
            pills.add(activity.getResources().getQuantityString(plural, count, count));
        }
    }
}
