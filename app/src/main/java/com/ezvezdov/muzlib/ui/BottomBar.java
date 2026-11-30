package com.ezvezdov.muzlib.ui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.R;

/**
 * "Controls at the bottom" (Settings): the main screen's search field and filters moved from
 * the top into a bar at the bottom, within thumb reach (pages keep their top bar). The bar
 * sits just above the collapsed download queue, or above the keyboard while typing.
 */
final class BottomBar {

    private final ViewGroup root;
    private final LinearLayout bar;
    private final QueueSheet queueSheet;
    /** Space under the bar, where the collapsed queue is (0 without one). */
    private int margin;
    private final int padding;

    /** Whether the user chose controls at the bottom. */
    static boolean enabled(AppCompatActivity activity) {
        return new Preferences(activity).bottomControls();
    }

    /**
     * Moves {@code controls} (top to bottom) from where they are into a new bar at the bottom of
     * the screen's root ({@code R.id.main}, a CoordinatorLayout), under the download queue.
     */
    BottomBar(AppCompatActivity activity, QueueSheet queueSheet, View... controls) {
        this.queueSheet = queueSheet;
        root = activity.findViewById(R.id.main);
        bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_bottom_bar);
        padding = dp(activity, 4);
        bar.setPadding(0, padding, 0, padding);
        bar.setClickable(true); // taps on it don't reach the list behind
        for (View control : controls) {
            ((ViewGroup) control.getParent()).removeView(control);
            bar.addView(control);
        }
        CoordinatorLayout.LayoutParams params = new CoordinatorLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = android.view.Gravity.BOTTOM;
        // Under the queue, which covers it when opened
        root.addView(bar, root.indexOfChild(activity.findViewById(R.id.queue_sheet)), params);
    }

    /**
     * Keeps the bar's controls above the collapsed queue, the navigation bar and the keyboard.
     * The bar sits on the queue; without one it reaches down behind the navigation bar (or
     * keyboard), so nothing shows under it.
     */
    void place() {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        int system = insets == null ? 0 : insets.getInsets(
                WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()).bottom;
        margin = queueSheet.bottomSpace();
        int below = padding + Math.max(0, system - margin);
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

    /** How much of the screen's bottom the bar and what's under it cover. */
    int coveredHeight() {
        return bar.getHeight() + margin;
    }

    /** Calls {@code listener} when the bar's height changes (e.g. once it's laid out). */
    void setOnHeightChanged(Runnable listener) {
        bar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || b != ob) {
                listener.run();
            }
        });
    }

    private static int dp(AppCompatActivity activity, int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }
}
