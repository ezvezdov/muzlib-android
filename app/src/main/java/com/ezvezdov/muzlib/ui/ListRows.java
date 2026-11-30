package com.ezvezdov.muzlib.ui;

import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ezvezdov.muzlib.R;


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
}
