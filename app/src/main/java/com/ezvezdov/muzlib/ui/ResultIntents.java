package com.ezvezdov.muzlib.ui;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;

/** Passes results between screens, and opens or shares them on YouTube Music. */
final class ResultIntents {

    private static final String PREFIX = "result.";

    private ResultIntents() {
    }

    static Intent put(Intent intent, SearchResult result) {
        return intent.putExtra(PREFIX + "id", result.id())
                .putExtra(PREFIX + "type", result.type().name())
                .putExtra(PREFIX + "title", result.title())
                .putExtra(PREFIX + "name", result.name())
                .putExtra(PREFIX + "artists", result.artists())
                .putExtra(PREFIX + "album", result.album())
                .putExtra(PREFIX + "thumbnail", result.thumbnailUrl())
                .putExtra(PREFIX + "info", result.info())
                .putExtra(PREFIX + "link", result.link());
    }

    /** The result put into the intent, or null. */
    static SearchResult get(Intent intent) {
        String id = intent.getStringExtra(PREFIX + "id");
        if (id == null) {
            return null;
        }
        return new SearchResult(id, SearchType.valueOf(intent.getStringExtra(PREFIX + "type")),
                string(intent, "title"), string(intent, "name"), string(intent, "artists"), string(intent, "album"),
                string(intent, "thumbnail"), string(intent, "info"), string(intent, "link"));
    }

    private static String string(Intent intent, String key) {
        String value = intent.getStringExtra(PREFIX + key);
        return value == null ? "" : value;
    }

    /** Opens the result in the YouTube Music app, or the browser without it. */
    static void open(Context context, SearchResult result) {
        if (result.link().isEmpty()) {
            return;
        }
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(result.link())));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(context, R.string.no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    /** Shares the result's YouTube Music link through the share sheet. */
    static void share(Context context, SearchResult result) {
        if (result.link().isEmpty()) {
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, result.title())
                .putExtra(Intent.EXTRA_TEXT, result.title() + "\n" + result.link());
        context.startActivity(Intent.createChooser(send, null));
    }
}
