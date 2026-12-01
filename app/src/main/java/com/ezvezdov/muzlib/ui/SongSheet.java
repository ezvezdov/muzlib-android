package com.ezvezdov.muzlib.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.function.Consumer;

/**
 * A song's details in a bottom sheet, laid out like the pages: big rounded cover, bold title,
 * sections with its artists and album (see {@link SongLinks}), then a big Download button and
 * round Play (streams it right here, see {@link SongPlayer}), Share and Open buttons.
 */
final class SongSheet {

    private SongSheet() {
    }

    /** @param onDownload adds the song to the download queue */
    static void show(Activity context, SearchResult song, ThumbnailLoader thumbnails, Consumer<SearchResult> onDownload) {
        show(context, song, thumbnails, onDownload, null);
    }

    /**
     * @param onDownload  adds the song to the download queue
     * @param shownAlbum  the album whose page is open (no Open album for it), or {@code null}
     */
    @SuppressLint("InflateParams") // a dialog's content has no parent to inflate into
    static void show(Activity context, SearchResult song, ThumbnailLoader thumbnails,
                     Consumer<SearchResult> onDownload, SearchResult shownAlbum) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.sheet_song, null);
        dialog.setContentView(view);

        ((TextView) view.findViewById(R.id.song_title)).setText(song.name());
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
        view.findViewById(R.id.song_play_box).setVisibility(song.link().isEmpty() ? View.GONE : View.VISIBLE);
        SongPlayer player = new SongPlayer(view, song);
        share.setOnClickListener(v -> ResultIntents.share(context, song));
        // The stream is found after the artists and album: all lookups take turns, and it's slow
        new SongLinks(context, dialog, view, song, shownAlbum, thumbnails, player::prefetch).show();
        // Open all the way: the cover and buttons don't fit the half-open height
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.show();
    }
}
