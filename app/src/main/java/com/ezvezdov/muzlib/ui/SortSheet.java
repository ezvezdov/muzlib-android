package com.ezvezdov.muzlib.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;

import java.util.function.Consumer;

/**
 * "Sort by" in a bottom sheet: what's sorted, Asc / Desc, and a row per field, the chosen one
 * filled. A choice applies at once; the sheet stays open until swiped away.
 */
final class SortSheet {

    private SortSheet() {
    }

    /**
     * @param subject  what's sorted, shown above "Sort by", e.g. "Albums & EPs"
     * @param onChosen called with every new choice
     */
    @SuppressLint("InflateParams") // a dialog's content has no parent to inflate into
    static void show(Context context, String subject, ReleaseSort current, Consumer<ReleaseSort> onChosen) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.sheet_sort, null);
        dialog.setContentView(view);
        ((TextView) view.findViewById(R.id.sort_subject)).setText(subject);

        ReleaseSort[] chosen = {current};
        MaterialButtonToggleGroup direction = view.findViewById(R.id.sort_direction);
        direction.check(current.descending() ? R.id.sort_descending : R.id.sort_ascending);

        LinearLayout fields = view.findViewById(R.id.sort_fields);
        TextView[] rows = new TextView[ReleaseSort.Field.values().length];
        Runnable redraw = () -> {
            for (ReleaseSort.Field field : ReleaseSort.Field.values()) {
                TextView row = rows[field.ordinal()];
                boolean selected = field == chosen[0].field();
                row.setSelected(selected);
                row.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
                row.setTextColor(MaterialColors.getColor(row, selected
                        ? com.google.android.material.R.attr.colorOnSecondaryContainer
                        : com.google.android.material.R.attr.colorOnSurface));
            }
        };
        for (ReleaseSort.Field field : ReleaseSort.Field.values()) {
            TextView row = row(context, label(context, field));
            row.setOnClickListener(v -> {
                chosen[0] = ReleaseSort.of(field, chosen[0].descending());
                redraw.run();
                onChosen.accept(chosen[0]);
            });
            rows[field.ordinal()] = row;
            fields.addView(row);
        }
        direction.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                chosen[0] = ReleaseSort.of(chosen[0].field(), checkedId == R.id.sort_descending);
                onChosen.accept(chosen[0]);
            }
        });
        redraw.run();
        dialog.show();
    }

    private static TextView row(Context context, String text) {
        TextView row = new TextView(context);
        row.setText(text);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_sort_option);
        row.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        int padding = dp(context, 24);
        row.setPadding(padding, 0, padding, 0);
        row.setMinHeight(dp(context, 64));
        row.setClickable(true);
        row.setFocusable(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(context, 3);
        row.setLayoutParams(params);
        return row;
    }

    private static int dp(Context context, int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics());
    }

    /** Shows an order on a sort button: the field and an arrow for the direction, e.g. "Year ↓". */
    static void showOn(MaterialButton button, ReleaseSort sort) {
        Context context = button.getContext();
        String field = label(context, sort.field());
        button.setText(field);
        button.setIconResource(sort.descending() ? R.drawable.ic_arrow_downward : R.drawable.ic_arrow_upward);
        button.setContentDescription(context.getString(R.string.sort_description, field + ", "
                + context.getString(sort.descending() ? R.string.sort_descending : R.string.sort_ascending)));
    }

    static String label(Context context, ReleaseSort.Field field) {
        return context.getString(switch (field) {
            case NAME -> R.string.sort_name;
            case YEAR -> R.string.sort_year;
            case POPULARITY -> R.string.sort_popularity;
        });
    }
}
