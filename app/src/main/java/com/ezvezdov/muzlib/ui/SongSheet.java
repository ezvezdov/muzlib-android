package com.ezvezdov.muzlib.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.function.Consumer;

/** A song's details in a bottom sheet: cover, title, artists, album; download, open, share. */
final class SongSheet {

    private SongSheet() {
    }

    /** @param onDownload adds the song to the download queue */
    static void show(Context context, SearchResult song, ThumbnailLoader thumbnails, Consumer<SearchResult> onDownload) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.sheet_song, null);
        dialog.setContentView(view);

        ((TextView) view.findViewById(R.id.song_title)).setText(song.name());
        TextView artists = view.findViewById(R.id.song_artists);
        artists.setText(song.artists());
        artists.setVisibility(song.artists().isEmpty() ? View.GONE : View.VISIBLE);
        TextView album = view.findViewById(R.id.song_album);
        album.setText(song.album());
        album.setVisibility(song.album().isEmpty() ? View.GONE : View.VISIBLE);
        ImageView cover = view.findViewById(R.id.song_cover);
        thumbnails.load(song.thumbnailUrl(), cover::setImageBitmap);

        Button download = view.findViewById(R.id.song_download);
        download.setOnClickListener(v -> {
            dialog.dismiss();
            onDownload.accept(song);
        });
        Button open = view.findViewById(R.id.song_open);
        Button share = view.findViewById(R.id.song_share);
        open.setEnabled(!song.link().isEmpty());
        share.setEnabled(!song.link().isEmpty());
        open.setOnClickListener(v -> ResultIntents.open(context, song));
        share.setOnClickListener(v -> ResultIntents.share(context, song));
        dialog.show();
    }
}
