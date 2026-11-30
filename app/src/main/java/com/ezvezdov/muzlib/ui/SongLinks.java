package com.ezvezdov.muzlib.ui;

import android.app.Activity;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SongPage;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.ShapeAppearanceModel;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The song sheet's sections: "ARTISTS" with a row for each of the song's artists (small round
 * photo, name) and "ALBUM" with its album (small cover, name), each row opening its page.
 *
 * <p>The rows show at once, from the names the song already has (the album waits if the song
 * doesn't name its album). Where they lead (see {@link MusicDownloader#songPage}) is
 * found in the background; a tap before that runs once it's found. Artist photos come last.
 */
final class SongLinks {

    private final Activity activity;
    private final BottomSheetDialog dialog;
    private final ViewGroup sheet;
    private final SearchResult song;
    private final SearchResult shownAlbum;
    private final ThumbnailLoader thumbnails;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ViewGroup cards;
    private final List<View> artistCards = new ArrayList<>();
    /** The artists' section, and the album's (null while unknown). */
    private View artistSection;
    private View albumCard;
    /** Set once found. */
    private SongPage page;
    /** A tap made before the page was found. */
    private Consumer<SongPage> pending;
    /** Run once everything is found (photos included). */
    private final Runnable onDone;

    SongLinks(Activity activity, BottomSheetDialog dialog, View sheet, SearchResult song,
              SearchResult shownAlbum, ThumbnailLoader thumbnails, Runnable onDone) {
        this.onDone = onDone;
        this.activity = activity;
        this.dialog = dialog;
        this.sheet = (ViewGroup) sheet;
        this.song = song;
        this.shownAlbum = shownAlbum;
        this.thumbnails = thumbnails;
        cards = sheet.findViewById(R.id.song_links);
    }

    void show() {
        List<String> names = new ArrayList<>();
        for (String name : song.artists().split(", ")) {
            if (!name.isBlank()) {
                names.add(name);
            }
        }
        setArtists(names);
        // No album card on the album's own page
        if (shownAlbum == null && !song.album().isEmpty()) {
            setAlbum(song.album());
        }
        dialog.setOnDismissListener(d -> worker.shutdownNow());
        worker.execute(this::find);
    }

    private void find() {
        findAll();
        onUi(onDone);
    }

    private void findAll() {
        MusicDownloader downloader = ((MuzlibApplication) activity.getApplication()).downloader();
        SongPage found;
        try {
            found = downloader.songPage(song);
        } catch (MuzlibException e) {
            onUi(() -> {
                pending = null;
                animate();
                cards.removeAllViews(); // nowhere to go
            });
            return;
        }
        onUi(() -> found(found));
        // Then the photos the artists don't have yet, one by one
        List<SearchResult> artists = found.artists();
        for (int i = 0; i < artists.size(); i++) {
            if (!artists.get(i).thumbnailUrl().isEmpty()) {
                continue;
            }
            try {
                String url = downloader.artistPicture(artists.get(i));
                int index = i;
                onUi(() -> loadPhoto(artistCards, index, url));
            } catch (MuzlibException e) {
                // the photo stays blank
            }
        }
    }

    private void found(SongPage found) {
        page = found;
        List<String> names = new ArrayList<>();
        for (SearchResult artist : found.artists()) {
            names.add(artist.name());
        }
        if (!names.equals(shownNames())) {
            animate();
            setArtists(names);
        }
        for (int i = 0; i < found.artists().size(); i++) {
            loadPhoto(artistCards, i, found.artists().get(i).thumbnailUrl());
        }
        SearchResult album = found.album();
        if (album == null || shownAlbum != null) {
            if (albumCard != null) {
                animate();
                cards.removeView(albumCard);
                albumCard = null;
            }
        } else if (albumCard == null) {
            animate();
            setAlbum(album.name());
        } else {
            ((TextView) albumCard.findViewById(R.id.link_row_name)).setText(album.name());
        }
        if (pending != null) {
            Consumer<SongPage> tap = pending;
            pending = null;
            tap.accept(found);
        }
    }

    /** The artists' section, before the album's: a row per artist. */
    private void setArtists(List<String> names) {
        if (artistSection != null) {
            cards.removeView(artistSection);
            artistSection = null;
        }
        artistCards.clear();
        if (names.isEmpty()) {
            return;
        }
        artistSection = section(names.size() > 1 ? R.string.type_artists : R.string.type_artist);
        ViewGroup rows = artistSection.findViewById(R.id.link_section_rows);
        for (int i = 0; i < names.size(); i++) {
            int index = i;
            View row = row(rows, R.string.type_artist, names.get(i), v -> whenFound(found ->
                    open(index < found.artists().size() ? found.artists().get(index) : null)));
            artistCards.add(row);
            rows.addView(row);
        }
        cards.addView(artistSection, 0);
    }

    /** The album's section: the song's cover, small, with rounded corners. */
    private void setAlbum(String name) {
        albumCard = section(R.string.type_album);
        ViewGroup rows = albumCard.findViewById(R.id.link_section_rows);
        View row = row(rows, R.string.type_album, name, v -> whenFound(found -> open(found.album())));
        ShapeableImageView cover = row.findViewById(R.id.link_row_photo);
        cover.setShapeAppearanceModel(ShapeAppearanceModel.builder()
                .setAllCornerSizes(8 * activity.getResources().getDisplayMetrics().density).build());
        thumbnails.load(Pictures.medium(song.thumbnailUrl()), cover::setImageBitmap);
        rows.addView(row);
        cards.addView(albumCard);
    }

    private View section(int label) {
        View section = LayoutInflater.from(activity).inflate(R.layout.item_link_section, cards, false);
        ((TextView) section.findViewById(R.id.link_section_label)).setText(label);
        return section;
    }

    private View row(ViewGroup rows, int label, String name, View.OnClickListener onClick) {
        View row = LayoutInflater.from(activity).inflate(R.layout.item_link_row, rows, false);
        ((TextView) row.findViewById(R.id.link_row_name)).setText(name);
        row.setContentDescription(activity.getString(label) + ", " + name);
        row.setOnClickListener(onClick);
        return row;
    }

    private List<String> shownNames() {
        List<String> names = new ArrayList<>();
        for (View card : artistCards) {
            names.add(((TextView) card.findViewById(R.id.link_row_name)).getText().toString());
        }
        return names;
    }

    private void loadPhoto(List<View> from, int index, String url) {
        if (index < from.size() && !url.isEmpty()) {
            thumbnails.load(Pictures.medium(url), ((ShapeableImageView) from.get(index)
                    .findViewById(R.id.link_row_photo))::setImageBitmap);
        }
    }

    private void animate() {
        TransitionManager.beginDelayedTransition(sheet, new AutoTransition().setDuration(200));
    }

    private void whenFound(Consumer<SongPage> tap) {
        if (page != null) {
            tap.accept(page);
        } else {
            pending = tap;
        }
    }

    /** Opens an album's or artist's page and closes the sheet; nothing if it's unknown. */
    private void open(SearchResult result) {
        if (result == null) {
            return;
        }
        dialog.dismiss();
        BrowseActivity.open(activity, result);
    }

    private void onUi(Runnable action) {
        activity.runOnUiThread(() -> {
            if (dialog.isShowing()) {
                action.run();
            }
        });
    }
}
