package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.ChipGroup;

import java.util.function.Consumer;

/**
 * A song's details in a bottom sheet, laid out like the pages: big rounded cover, bold title,
 * pills with its artists and album, a big Download button and round Share and Open buttons.
 */
final class SongSheet {

    private SongSheet() {
    }

    /** @param onDownload adds the song to the download queue */
    static void show(Context context, SearchResult song, ThumbnailLoader thumbnails, Consumer<SearchResult> onDownload) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.sheet_song, null);
        dialog.setContentView(view);

        ((TextView) view.findViewById(R.id.song_title)).setText(song.name());
        ChipGroup pills = view.findViewById(R.id.song_pills);
        for (String fact : new String[]{song.artists(), song.album()}) {
            if (!fact.isEmpty()) {
                TextView pill = (TextView) LayoutInflater.from(context).inflate(R.layout.item_count_pill, pills, false);
                pill.setText(fact);
                pills.addView(pill);
            }
        }
        pills.setVisibility(pills.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        ImageView cover = view.findViewById(R.id.song_cover);
        thumbnails.load(Pictures.large(song.thumbnailUrl()), cover::setImageBitmap);

        Button download = view.findViewById(R.id.song_download);
        download.setOnClickListener(v -> {
            dialog.dismiss();
            onDownload.accept(song);
        });
        Button open = view.findViewById(R.id.song_open);
        Button share = view.findViewById(R.id.song_share);
        open.setVisibility(song.link().isEmpty() ? View.GONE : View.VISIBLE);
        share.setVisibility(song.link().isEmpty() ? View.GONE : View.VISIBLE);
        open.setOnClickListener(v -> ResultIntents.open(context, song));
        share.setOnClickListener(v -> ResultIntents.share(context, song));
        // Open all the way: the cover and buttons don't fit the half-open height
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.show();
    }
}
