package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.ReleaseSort;
import com.google.android.material.button.MaterialButton;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Small one-row list parts for pages built from several lists (ConcatAdapter). */
final class ListRows {

    private ListRows() {
    }

    /** A row that's either shown or not. */
    abstract static class Optional extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private boolean visible;

        void setVisible(boolean show) {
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
    }

    /** A section title, e.g. "Songs". */
    static final class Title extends Optional {
        private final String title;

        Title(String title) {
            this.title = title;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_section, parent, false)) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ((TextView) holder.itemView).setText(title);
        }
    }

    /**
     * The sort button over a list, showing the field and direction (e.g. "Year ↓"); tapping it
     * opens the "Sort by" sheet.
     */
    static final class Sort extends Optional {
        private final String subject;
        private final Supplier<ReleaseSort> current;
        private final Consumer<ReleaseSort> onChosen;

        /** @param subject what's sorted, shown in the sheet, e.g. "Albums & EPs" */
        Sort(String subject, Supplier<ReleaseSort> current, Consumer<ReleaseSort> onChosen) {
            this.subject = subject;
            this.current = current;
            this.onChosen = onChosen;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_sort, parent, false);
            view.findViewById(R.id.sort_button).setOnClickListener(v ->
                    SortSheet.show(v.getContext(), subject, current.get(), sort -> {
                        onChosen.accept(sort);
                        notifyItemChanged(0);
                    }));
            return new RecyclerView.ViewHolder(view) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            show(holder.itemView.findViewById(R.id.sort_button), current.get());
        }

        /** Shows an order on a sort button: the field and an arrow for the direction. */
        static void show(MaterialButton button, ReleaseSort sort) {
            Context context = button.getContext();
            String field = SortSheet.label(context, sort.field());
            button.setText(field);
            button.setIconResource(sort.descending() ? R.drawable.ic_arrow_downward : R.drawable.ic_arrow_upward);
            button.setContentDescription(context.getString(R.string.sort_description, field + ", "
                    + context.getString(sort.descending() ? R.string.sort_descending : R.string.sort_ascending)));
        }
    }
}
