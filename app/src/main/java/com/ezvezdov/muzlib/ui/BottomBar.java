package com.ezvezdov.muzlib.ui;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.R;

/**
 * A bar at the bottom of a screen, just above the collapsed download queue (or the keyboard
 * while typing), within thumb reach: with "Controls at the bottom" (Settings), the main
 * screen's search field and filters. It hides itself while it has nothing to show.
 */
final class BottomBar {

    private final ViewGroup root;
    private final LinearLayout bar;
    private final QueueSheet queueSheet;
    private final int padding;
    /** Space under the bar, where the collapsed queue is (0 without one). */
    private int margin;
    private Runnable onHeightChanged = () -> { };

    /** Whether the user chose controls at the bottom. */
    static boolean enabled(AppCompatActivity activity) {
        return new Preferences(activity).bottomControls();
    }

    /** Adds an empty bar to the bottom of the screen's root ({@code R.id.main}), under the queue. */
    BottomBar(AppCompatActivity activity, QueueSheet queueSheet) {
        this.queueSheet = queueSheet;
        root = activity.findViewById(R.id.main);
        bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_bottom_bar);
        padding = (int) (4 * activity.getResources().getDisplayMetrics().density);
        bar.setPadding(0, padding, 0, padding);
        bar.setClickable(true); // taps on it don't reach the list behind
        bar.setVisibility(View.GONE);
        CoordinatorLayout.LayoutParams params = new CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.BOTTOM;
        // Under the queue, which covers it when opened
        root.addView(bar, root.indexOfChild(activity.findViewById(R.id.queue_sheet)), params);
        bar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || b != ob) {
                onHeightChanged.run();
            }
        });
    }

    /** Moves {@code controls} (top to bottom) from where they are to the end of the bar. */
    void add(View... controls) {
        for (View control : controls) {
            if (control.getParent() != null) {
                ((ViewGroup) control.getParent()).removeView(control);
            }
            bar.addView(control);
        }
        refresh();
    }

    /** Shows the bar if something in it is visible; call when a control shows or hides. */
    void refresh() {
        boolean any = false;
        for (int i = 0; i < bar.getChildCount(); i++) {
            any |= bar.getChildAt(i).getVisibility() == View.VISIBLE;
        }
        int visibility = any ? View.VISIBLE : View.GONE;
        if (bar.getVisibility() != visibility) {
            bar.setVisibility(visibility);
            onHeightChanged.run(); // a hidden bar isn't laid out, so its listener wouldn't tell
        }
    }

    /**
     * Keeps the bar's controls above the collapsed queue, the navigation bar and the keyboard.
     * The bar sits on the queue; without one it reaches down behind the navigation bar (or
     * keyboard), so nothing shows under it.
     */
    void place() {
        margin = queueSheet.bottomSpace();
        int below = padding + Math.max(0, systemBottom() - margin);
        if (bar.getPaddingBottom() != below) {
            bar.post(() -> bar.setPadding(0, padding, 0, below));
        }
        CoordinatorLayout.LayoutParams params = (CoordinatorLayout.LayoutParams) bar.getLayoutParams();
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin;
            // Called from layout listeners; changing layout inside the layout pass would relayout twice
            bar.post(() -> bar.setLayoutParams(params));
        }
    }

    /** How much of the screen's bottom the bar, the queue, navigation bar and keyboard cover. */
    int coveredHeight() {
        if (bar.getVisibility() != View.VISIBLE) {
            return Math.max(queueSheet.bottomSpace(), systemBottom());
        }
        return bar.getHeight() + margin;
    }

    /** Calls {@code listener} when the bar's height changes (e.g. once it's laid out). */
    void setOnHeightChanged(Runnable listener) {
        onHeightChanged = listener;
    }

    private int systemBottom() {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        return insets == null ? 0 : insets.getInsets(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()).bottom;
    }
}
